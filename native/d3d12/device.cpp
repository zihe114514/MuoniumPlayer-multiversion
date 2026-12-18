#include <windows.h>
#include <d3d12.h>
#include <dxgi1_4.h>
#include <wrl/client.h>
#include <jni.h>
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <memory>
#include <new>

using Microsoft::WRL::ComPtr;

namespace {
constexpr int count = 3;
constexpr int capacity = count + 16;
constexpr auto format = DXGI_FORMAT_R8G8B8A8_UNORM;
static_assert(sizeof(jlong) == sizeof(void*) && sizeof(LUID) == sizeof(jlong));

struct Handle {
    HANDLE value = nullptr;
    Handle() = default;
    Handle(const Handle&) = delete;
    void reset() {
        if (value) CloseHandle(value);
        value = nullptr;
    }
    ~Handle() { reset(); }
};

struct Timeline {
    ComPtr<ID3D12Fence> fence;
    Handle shared;
};

struct Slot {
    ComPtr<ID3D12Resource> image;
    Handle shared;
    ComPtr<ID3D12CommandAllocator> commands;
    ComPtr<ID3D12GraphicsCommandList> acquire, release;
    UINT64 lastWrite = 0;
};

// Each device has one owner. GL receives NT handles, never COM pointers.
struct Device {
    ComPtr<IDXGIAdapter1> adapter;
    ComPtr<ID3D12Device> gpu;
    ComPtr<ID3D12CommandQueue> queue;
    Timeline produced, consumed;
    Slot slots[capacity];
    UINT64 sequence = 0;

    bool ok(JNIEnv* env, HRESULT hr, const char* where) const {
        if (SUCCEEDED(hr)) return true;
        char msg[200];
        std::snprintf(msg, sizeof msg, "%s HRESULT=0x%08lx removed=0x%08lx", where,
                      (unsigned long)hr, (unsigned long)(gpu ? gpu->GetDeviceRemovedReason() : S_OK));
        auto type = env->FindClass("java/lang/IllegalStateException");
        if (type) env->ThrowNew(type, msg);
        return false;
    }

    bool timeline(JNIEnv* env, Timeline& t) {
        return ok(env, gpu->CreateFence(0, D3D12_FENCE_FLAG_SHARED, IID_PPV_ARGS(&t.fence)), "CreateFence")
            && ok(env, gpu->CreateSharedHandle(t.fence.Get(), nullptr, GENERIC_ALL, nullptr, &t.shared.value),
                  "Share fence");
    }

    // Ganesh initially assumes COMMON and tracks RENDER_TARGET after drawing.
    // Temporarily hand it back in COMMON, then restore the tracked state before reuse.
    bool barrier(JNIEnv* env, Slot& s, ComPtr<ID3D12GraphicsCommandList>& list,
                 D3D12_RESOURCE_STATES before, D3D12_RESOURCE_STATES after) {
        if (!ok(env, gpu->CreateCommandList(0, D3D12_COMMAND_LIST_TYPE_DIRECT,
                    s.commands.Get(), nullptr, IID_PPV_ARGS(&list)), "Create barrier list")) return false;
        D3D12_RESOURCE_BARRIER b{};
        b.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
        b.Transition = {s.image.Get(), D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES, before, after};
        list->ResourceBarrier(1, &b);
        return ok(env, list->Close(), "Close barrier list");
    }

    bool init(JNIEnv* env, jlong adapterId, int width, int height) {
        LUID luid{};
        std::memcpy(&luid, &adapterId, sizeof luid);
        ComPtr<IDXGIFactory4> factory;
        D3D12_COMMAND_QUEUE_DESC q{};
        q.Type = D3D12_COMMAND_LIST_TYPE_DIRECT;
        if (!ok(env, CreateDXGIFactory1(IID_PPV_ARGS(&factory)), "CreateDXGIFactory1")
            || !ok(env, factory->EnumAdapterByLuid(luid, IID_PPV_ARGS(&adapter)), "GL adapter lookup")
            || !ok(env, D3D12CreateDevice(adapter.Get(), D3D_FEATURE_LEVEL_11_0,
                                          IID_PPV_ARGS(&gpu)), "D3D12CreateDevice")
            || !ok(env, gpu->CreateCommandQueue(&q, IID_PPV_ARGS(&queue)), "CreateCommandQueue")
            || !timeline(env, produced) || !timeline(env, consumed)) return false;

        for (int i = 0; i < count; i++)
            if (!allocate(env, slots[i], width, height)) return false;
        return true;
    }

    bool allocate(JNIEnv* env, Slot& s, int width, int height) {
        D3D12_HEAP_PROPERTIES heap{};
        heap.Type = D3D12_HEAP_TYPE_DEFAULT;
        heap.CreationNodeMask = heap.VisibleNodeMask = 1;
        D3D12_RESOURCE_DESC r{};
        r.Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D;
        r.Width = width;
        r.Height = height;
        r.DepthOrArraySize = r.MipLevels = 1;
        r.SampleDesc.Count = 1;
        r.Format = format;
        r.Flags = D3D12_RESOURCE_FLAG_ALLOW_RENDER_TARGET;
        if (!ok(env, gpu->CreateCommittedResource(&heap, D3D12_HEAP_FLAG_SHARED, &r,
                         D3D12_RESOURCE_STATE_COMMON, nullptr, IID_PPV_ARGS(&s.image)), "Allocate RGBA8")
                || !ok(env, gpu->CreateSharedHandle(s.image.Get(), nullptr, GENERIC_ALL,
                                                    nullptr, &s.shared.value), "Share RGBA8")
                || !ok(env, gpu->CreateCommandAllocator(D3D12_COMMAND_LIST_TYPE_DIRECT, IID_PPV_ARGS(&s.commands)), "Create allocator")
                || !barrier(env, s, s.acquire, D3D12_RESOURCE_STATE_COMMON, D3D12_RESOURCE_STATE_RENDER_TARGET)
                || !barrier(env, s, s.release, D3D12_RESOURCE_STATE_RENDER_TARGET, D3D12_RESOURCE_STATE_COMMON))
            return false;
        return true;
    }

    void execute(ID3D12CommandList* list) { queue->ExecuteCommandLists(1, &list); }

    bool drain(JNIEnv* env, Timeline& t, UINT64 value) const {
        if (!value) return true;
        if (t.fence->GetCompletedValue() < value) {
            Handle event;
            event.value = CreateEventW(nullptr, FALSE, FALSE, nullptr);
            if (!event.value) return ok(env, HRESULT_FROM_WIN32(GetLastError()), "CreateEvent");
            if (!ok(env, t.fence->SetEventOnCompletion(value, event.value), "SetEventOnCompletion")) return false;
            const auto result = WaitForSingleObject(event.value, 5000);
            if (result != WAIT_OBJECT_0)
                return ok(env, HRESULT_FROM_WIN32(result == WAIT_TIMEOUT ? ERROR_TIMEOUT : GetLastError()),
                          "Drain fence");
        }
        const auto done = t.fence->GetCompletedValue();
        return ok(env, done == UINT64_MAX || done < value ? DXGI_ERROR_DEVICE_REMOVED : S_OK, "Drain");
    }
};
Device* device(jlong p) { return reinterpret_cast<Device*>(p); }
template<class T> jlong ptr(T* p) { return reinterpret_cast<jlong>(p); }
}

#define ENTRY(name) JNICALL Java_com_muoniumplayer_render_d3d12_D3DDevice_##name

extern "C" JNIEXPORT jint ENTRY(abiVersion)(JNIEnv*, jclass) { return 2; }

extern "C" JNIEXPORT jlongArray ENTRY(input)(JNIEnv* env, jclass, jlong p, jint slot, jint w, jint h) {
    auto d = device(p);
    if (!d->ok(env, slot >= count && slot < capacity && ((w > 0 && h > 0) || (!w && !h))
                 ? S_OK : E_INVALIDARG, "Input")) return nullptr;
    auto& s = d->slots[slot];
    if (s.image) {
        // Java has released the GL view and the Skija wrapper after both queues finished.
        auto done = d->produced.fence->GetCompletedValue();
        if (!d->ok(env, done != UINT64_MAX && done >= s.lastWrite ? S_OK : E_FAIL, "Input busy")) return nullptr;
        s.acquire.Reset();
        s.release.Reset();
        s.commands.Reset();
        s.shared.reset();
        s.image.Reset();
        s.lastWrite = 0;
    }
    if (!w) return nullptr;
    if (!d->allocate(env, s, w, h)) return nullptr;
    jlong values[] = {ptr(s.image.Get()), ptr(s.shared.value)};
    auto array = env->NewLongArray(2);
    if (array) env->SetLongArrayRegion(array, 0, 2, values);
    return array;
}

extern "C" JNIEXPORT jlongArray ENTRY(create)(JNIEnv* env, jclass, jlong luid, jint width, jint height) {
    auto d = std::unique_ptr<Device>(new (std::nothrow) Device());
    if (!d) {
        auto type = env->FindClass("java/lang/OutOfMemoryError");
        if (type) env->ThrowNew(type, "D3D12 device");
        return nullptr;
    }
    if (!d->init(env, luid, width, height)) return nullptr;
    // Matches D3DDevice. Only this setup call allocates a Java result.
    jlong values[7 + 2 * count] = {ptr(d.get()), ptr(d->adapter.Get()), ptr(d->gpu.Get()),
        ptr(d->queue.Get()), format, ptr(d->produced.shared.value), ptr(d->consumed.shared.value)};
    for (int i = 0; i < count; i++) {
        values[7 + i * 2] = ptr(d->slots[i].image.Get());
        values[8 + i * 2] = ptr(d->slots[i].shared.value);
    }
    auto array = env->NewLongArray(7 + 2 * count);
    if (!array) return nullptr;
    env->SetLongArrayRegion(array, 0, 7 + 2 * count, values);
    if (!env->ExceptionCheck()) d.release();
    return array;
}

extern "C" JNIEXPORT jlong ENTRY(completed)(JNIEnv* env, jclass, jlong p, jboolean gl) {
    auto d = device(p);
    const auto value = (gl ? d->consumed : d->produced).fence->GetCompletedValue();
    if (value == UINT64_MAX) d->ok(env, DXGI_ERROR_DEVICE_REMOVED, "Fence");
    return (jlong)value;
}

extern "C" JNIEXPORT void ENTRY(begin)(JNIEnv* env, jclass, jlong p, jint slot, jlong released) {
    auto d = device(p);
    if (!d->ok(env, slot >= 0 && slot < capacity && d->slots[slot].image ? S_OK : E_INVALIDARG, "Slot")) return;
    auto& s = d->slots[slot];
    if (released && !d->ok(env, d->queue->Wait(d->consumed.fence.Get(), released), "Wait GL")) return;
    if (s.lastWrite) {
        d->execute(s.acquire.Get());
    }
}

extern "C" JNIEXPORT jlong ENTRY(end)(JNIEnv* env, jclass, jlong p, jint slot) {
    auto d = device(p);
    if (!d->ok(env, slot >= 0 && slot < capacity && d->slots[slot].image ? S_OK : E_INVALIDARG, "Slot")) return 0;
    auto& s = d->slots[slot];
    d->execute(s.release.Get());
    if (!d->ok(env, d->queue->Signal(d->produced.fence.Get(), ++d->sequence), "Signal DX12")) return 0;
    s.lastWrite = d->sequence;
    return (jlong)d->sequence;
}

extern "C" JNIEXPORT void ENTRY(drain)(JNIEnv* env, jclass, jlong p, jlong released) {
    auto d = device(p);
    if (d->ok(env, d->queue->Signal(d->produced.fence.Get(), ++d->sequence), "Stop queue")
        && d->drain(env, d->produced, d->sequence))
        d->drain(env, d->consumed, released);
}

extern "C" JNIEXPORT void ENTRY(destroy)(JNIEnv*, jclass, jlong p) {
    delete device(p);
}
