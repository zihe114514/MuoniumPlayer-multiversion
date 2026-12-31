#include <windows.h>
#include <d3d12.h>
#include <dxgi1_4.h>
#include <dcomp.h>
#include <wrl/client.h>
#include <jni.h>
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <memory>
#include <new>
#include <utility>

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

// A read-only reference to one completed UI layer, never a swap-chain buffer.
// A pending layer can outlive the window-side context during a resize.
struct UiLayer {
    ComPtr<ID3D12Resource> image;
    ComPtr<ID3D12Fence> ready, sampled;
    UINT64 value = 0;
};

struct Slot {
    ComPtr<ID3D12Resource> image;
    Handle shared;
    ComPtr<ID3D12CommandAllocator> commands;
    ComPtr<ID3D12GraphicsCommandList> acquire, release;
    UINT64 lastWrite = 0;
    ComPtr<ID3D12CommandAllocator> copyAllocator;
    ComPtr<ID3D12GraphicsCommandList> copy;
    UiLayer inFlight;
    bool copied = false;
};

// Each device has one owner. GL receives NT handles, never COM pointers.
struct Device {
    ComPtr<IDXGIAdapter1> adapter;
    ComPtr<ID3D12Device> gpu;
    ComPtr<ID3D12CommandQueue> queue;
    Timeline produced, consumed;
    // GL returns and composition reads are independent timelines.
    ComPtr<ID3D12Fence> sampled;
    UINT64 copies = 0;
    ComPtr<IDXGISwapChain3> chain;
    Handle latency;
    ComPtr<IDCompositionDevice> composition;
    ComPtr<IDCompositionTarget> target;
    ComPtr<IDCompositionVisual> visual;
    HWND window = nullptr;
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

    // The swap chain does not require external GL objects. Prefer the GL adapter
    // for same-device glass, but allow portable scenes on the default adapter.
    bool compose(JNIEnv* env, HWND hwnd, int w, int h, jlong preferred) {
        DWORD pid = 0;
        GetWindowThreadProcessId(hwnd, &pid);
        if (!ok(env, pid == GetCurrentProcessId() ? S_OK : E_INVALIDARG, "Composition HWND")) return false;
        window = hwnd;
        ComPtr<IDXGIFactory4> factory;
        D3D12_COMMAND_QUEUE_DESC q{};
        q.Type = D3D12_COMMAND_LIST_TYPE_DIRECT;
        if (!ok(env, CreateDXGIFactory1(IID_PPV_ARGS(&factory)), "Composition factory")) return false;
        if (preferred) {
            LUID luid{};
            std::memcpy(&luid, &preferred, sizeof luid);
            if (SUCCEEDED(factory->EnumAdapterByLuid(luid, IID_PPV_ARGS(&adapter)))
                && FAILED(D3D12CreateDevice(adapter.Get(), D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&gpu)))) {
                adapter.Reset();
            }
        }
        if (!gpu && (!ok(env, D3D12CreateDevice(nullptr, D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&gpu)), "Composition GPU")
            || !ok(env, factory->EnumAdapterByLuid(gpu->GetAdapterLuid(), IID_PPV_ARGS(&adapter)), "Composition adapter")))
            return false;
        if (!ok(env, gpu->CreateCommandQueue(&q, IID_PPV_ARGS(&queue)), "Composition queue")
            || !ok(env, gpu->CreateFence(0, D3D12_FENCE_FLAG_NONE, IID_PPV_ARGS(&produced.fence)), "Composition fence"))
            return false;
        DXGI_SWAP_CHAIN_DESC1 desc{};
        desc.Width = w;
        desc.Height = h;
        desc.Format = format;
        desc.SampleDesc.Count = 1;
        desc.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
        desc.BufferCount = count;
        desc.Scaling = DXGI_SCALING_STRETCH;
        desc.SwapEffect = DXGI_SWAP_EFFECT_FLIP_SEQUENTIAL;
        desc.AlphaMode = DXGI_ALPHA_MODE_PREMULTIPLIED;
        desc.Flags = DXGI_SWAP_CHAIN_FLAG_FRAME_LATENCY_WAITABLE_OBJECT;
        ComPtr<IDXGISwapChain1> swap;
        if (!ok(env, factory->CreateSwapChainForComposition(queue.Get(), &desc, nullptr, &swap), "Composition swap chain")
            || !ok(env, swap.As(&chain), "SwapChain3")
            || !ok(env, chain->SetMaximumFrameLatency(1), "Composition frame latency")) return false;
        latency.value = chain->GetFrameLatencyWaitableObject();
        if (!ok(env, latency.value ? S_OK : E_FAIL, "Frame latency handle")) return false;
        for (UINT i = 0; i < count; ++i) {
            auto& s = slots[i];
            if (!ok(env, chain->GetBuffer(i, IID_PPV_ARGS(&s.image)), "Composition buffer")
                || !ok(env, gpu->CreateCommandAllocator(q.Type, IID_PPV_ARGS(&s.commands)), "Composition allocator")
                || !barrier(env, s, s.acquire, D3D12_RESOURCE_STATE_PRESENT, D3D12_RESOURCE_STATE_RENDER_TARGET)
                || !barrier(env, s, s.release, D3D12_RESOURCE_STATE_RENDER_TARGET, D3D12_RESOURCE_STATE_PRESENT))
                return false;
        }
        // Attach only after the first initialized frame has been presented.
        return ok(env, DCompositionCreateDevice(nullptr, IID_PPV_ARGS(&composition)), "DCompositionCreateDevice")
            && ok(env, composition->CreateTargetForHwnd(hwnd, TRUE, &target), "CreateTargetForHwnd")
            && ok(env, composition->CreateVisual(&visual), "CreateVisual")
            && ok(env, visual->SetContent(chain.Get()), "Visual content");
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

    // A closed copy list restores both resources to their original states.
    bool recordCopy(JNIEnv* env, Slot& out, const UiLayer& layer) {
        auto src = layer.image->GetDesc();
        auto dst = out.image->GetDesc();
        ComPtr<ID3D12Device> owner;
        if (!ok(env, layer.image->GetDevice(IID_PPV_ARGS(&owner)), "UI device")
            || !ok(env, owner.Get() == gpu.Get() && src.Width == dst.Width && src.Height == dst.Height
                    && src.Format == dst.Format ? S_OK : E_INVALIDARG, "UI layer mismatch"))
            return false;
        if (!out.copy) {
            if (!ok(env, gpu->CreateCommandAllocator(D3D12_COMMAND_LIST_TYPE_DIRECT,
                    IID_PPV_ARGS(&out.copyAllocator)), "UI copy allocator")
                || !ok(env, gpu->CreateCommandList(0, D3D12_COMMAND_LIST_TYPE_DIRECT, out.copyAllocator.Get(),
                    nullptr, IID_PPV_ARGS(&out.copy)), "UI copy commands")) return false;
        } else if (!ok(env, out.copyAllocator->Reset(), "Reset UI allocator")
                   || !ok(env, out.copy->Reset(out.copyAllocator.Get(), nullptr), "Reset UI commands")) return false;

        D3D12_RESOURCE_BARRIER barriers[2]{};
        barriers[0].Type = barriers[1].Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION;
        barriers[0].Transition = {layer.image.Get(), D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES,
                                  D3D12_RESOURCE_STATE_COMMON, D3D12_RESOURCE_STATE_COPY_SOURCE};
        barriers[1].Transition = {out.image.Get(), D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES,
                                  D3D12_RESOURCE_STATE_RENDER_TARGET, D3D12_RESOURCE_STATE_COPY_DEST};
        out.copy->ResourceBarrier(2, barriers);
        out.copy->CopyResource(out.image.Get(), layer.image.Get());
        for (auto& b : barriers) std::swap(b.Transition.StateBefore, b.Transition.StateAfter);
        out.copy->ResourceBarrier(2, barriers);
        return ok(env, out.copy->Close(), "Close UI copy");
    }

    UINT64 copyUi(JNIEnv* env, Slot& out, const UiLayer& layer) {
        if (!ok(env, !out.copied && layer.image ? S_OK : E_INVALIDARG, "UI copy slot")) return 0;
        // nextBuffer drained this slot's last submission. The retained reference
        // makes identity reliable, even if a live producer is replaced on resize.
        if (out.inFlight.image.Get() != layer.image.Get() && !recordCopy(env, out, layer)) return 0;
        if (!ok(env, queue->Wait(layer.ready.Get(), layer.value), "Wait UI layer")) return 0;
        out.inFlight = layer;
        out.copied = true;
        execute(out.copy.Get());
        if (!ok(env, queue->Signal(layer.sampled.Get(), ++copies), "Return UI layer")) return 0;
        return copies;
    }

    bool drain(JNIEnv* env, Timeline& t, UINT64 value) const {
        if (!value) return true;
        auto done = t.fence->GetCompletedValue();
        if (done < value) {
            Handle event;
            event.value = CreateEventW(nullptr, FALSE, FALSE, nullptr);
            if (!event.value) return ok(env, HRESULT_FROM_WIN32(GetLastError()), "CreateEvent");
            if (!ok(env, t.fence->SetEventOnCompletion(value, event.value), "SetEventOnCompletion")) return false;
            const auto result = WaitForSingleObject(event.value, 5000);
            if (result != WAIT_OBJECT_0)
                return ok(env, HRESULT_FROM_WIN32(result == WAIT_TIMEOUT ? ERROR_TIMEOUT : GetLastError()),
                          "Drain fence");
            done = t.fence->GetCompletedValue();
        }
        return ok(env, done == UINT64_MAX || done < value ? DXGI_ERROR_DEVICE_REMOVED : S_OK, "Drain");
    }
};
Device* device(jlong p) { return reinterpret_cast<Device*>(p); }
template<class T> jlong ptr(T* p) { return reinterpret_cast<jlong>(p); }
}

#define ENTRY(name) JNICALL Java_com_muoniumplayer_render_d3d12_D3DDevice_##name

extern "C" JNIEXPORT jint ENTRY(abiVersion)(JNIEnv*, jclass) { return 5; }

extern "C" JNIEXPORT jstring ENTRY(describeAdapter)(JNIEnv* env, jclass, jlong p) {
    DXGI_ADAPTER_DESC1 info{};
    if (FAILED(device(p)->adapter->GetDesc1(&info))) return nullptr;
    static_assert(sizeof(jchar) == sizeof(WCHAR));
    jsize length = 0;
    while (length < 128 && info.Description[length]) ++length;
    return env->NewString(reinterpret_cast<const jchar*>(info.Description), length);
}

extern "C" JNIEXPORT jlongArray ENTRY(createComposition)(JNIEnv* env, jclass, jlong hwnd, jint w, jint h, jlong preferred) {
    std::unique_ptr<Device> d(new (std::nothrow) Device());
    if (!d) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Composition device");
        return nullptr;
    }
    if (!d->compose(env, reinterpret_cast<HWND>(hwnd), w, h, preferred)) return nullptr;
    jlong values[7 + 2 * count] = {ptr(d.get()), ptr(d->adapter.Get()), ptr(d->gpu.Get()), ptr(d->queue.Get()), format};
    LUID luid = d->gpu->GetAdapterLuid();
    std::memcpy(&values[5], &luid, sizeof luid);
    for (int i = 0; i < count; ++i) values[7 + i * 2] = ptr(d->slots[i].image.Get());
    auto array = env->NewLongArray(7 + 2 * count);
    if (!array) return nullptr;
    env->SetLongArrayRegion(array, 0, 7 + 2 * count, values);
    if (!env->ExceptionCheck()) d.release();
    return array;
}

extern "C" JNIEXPORT jint ENTRY(nextBuffer)(JNIEnv* env, jclass, jlong p) {
    auto d = device(p);
    if (!d->ok(env, IsWindow(d->window) ? S_OK : E_HANDLE, "Window closed")) return -1;
    if (IsIconic(d->window)) return -2;
    DWORD result = WaitForSingleObject(d->latency.value, 50);
    if (result == WAIT_TIMEOUT) {
        d->ok(env, d->gpu->GetDeviceRemovedReason(), "Frame wait");
        return -1;
    }
    if (!d->ok(env, result == WAIT_OBJECT_0 ? S_OK : E_FAIL, "Frame wait")) return -1;
    UINT index = d->chain->GetCurrentBackBufferIndex();
    auto& s = d->slots[index];
    if (!d->drain(env, d->produced, s.lastWrite)) return -1;
    s.copied = false;
    if (s.lastWrite) d->execute(s.acquire.Get());
    return (jint)index;
}

extern "C" JNIEXPORT jlong ENTRY(layerCompleted)(JNIEnv* env, jclass, jlong p) {
    auto d = device(p);
    if (!d->sampled && !d->ok(env, d->gpu->CreateFence(0, D3D12_FENCE_FLAG_NONE,
            IID_PPV_ARGS(&d->sampled)), "UI read fence")) return 0;
    UINT64 value = d->sampled->GetCompletedValue();
    if (!d->ok(env, value != UINT64_MAX ? S_OK : DXGI_ERROR_DEVICE_REMOVED, "UI read fence")) return 0;
    return (jlong)value;
}

extern "C" JNIEXPORT jlong ENTRY(exportLayer)(JNIEnv* env, jclass, jlong p, jint index) {
    auto d = device(p);
    if (!d->ok(env, d->sampled && index >= 0 && index < count && d->slots[index].lastWrite
            ? S_OK : E_INVALIDARG, "Publish UI layer")) return 0;
    const auto& slot = d->slots[index];
    auto layer = new (std::nothrow) UiLayer{slot.image, d->produced.fence, d->sampled, slot.lastWrite};
    if (!layer) env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "UI layer");
    return ptr(layer);
}

extern "C" JNIEXPORT jlong ENTRY(copyLayer)(JNIEnv* env, jclass, jlong p, jint index, jlong source) {
    auto d = device(p);
    if (!d->ok(env, source && (UINT)index == d->chain->GetCurrentBackBufferIndex()
            ? S_OK : E_INVALIDARG, "UI target")) return 0;
    return (jlong)d->copyUi(env, d->slots[index], *reinterpret_cast<const UiLayer*>(source));
}

extern "C" JNIEXPORT void ENTRY(dropLayer)(JNIEnv*, jclass, jlong source) {
    delete reinterpret_cast<UiLayer*>(source);
}

// The Vulkan renderer imports the producer's three committed resources and two
// shared fences. Each foreign slot follows the matching swap-chain buffer.
extern "C" JNIEXPORT jlong ENTRY(copyVulkan)(JNIEnv* env, jclass, jlong p, jint index,
                                            jlong sharedDevice, jlong value) {
    auto d = device(p);
    auto source = device(sharedDevice);
    if (!d->ok(env, source && !source->chain && d->chain && index >= 0 && index < count
            && (UINT)index == d->chain->GetCurrentBackBufferIndex() && value > 0
            && (UINT64)value > source->sequence ? S_OK : E_INVALIDARG, "Vulkan presentation slot")) return 0;
    auto& out = d->slots[index];
    // Direct3D Ganesh normally performs the first PRESENT -> RENDER_TARGET transition.
    if (!out.lastWrite) d->execute(out.acquire.Get());
    source->sequence = (UINT64)value;
    UiLayer layer{source->slots[index].image, source->produced.fence, source->consumed.fence, source->sequence};
    return (jlong)d->copyUi(env, out, layer);
}

static void present(JNIEnv* env, jlong p, jint slot, UINT interval) {
    auto d = device(p);
    if (!d->ok(env, (UINT)slot == d->chain->GetCurrentBackBufferIndex() ? S_OK : E_INVALIDARG, "Back buffer")) return;
    auto& s = d->slots[slot];
    if (!s.copied) s.inFlight = {};
    d->execute(s.release.Get());
    if (!d->ok(env, d->chain->Present(interval, 0), "Composition Present")
        || !d->ok(env, d->queue->Signal(d->produced.fence.Get(), ++d->sequence), "Composition signal")) return;
    s.lastWrite = d->sequence;
    if (d->sequence == 1 && d->ok(env, d->target->SetRoot(d->visual.Get()), "SetRoot"))
        d->ok(env, d->composition->Commit(), "Composition commit");
}

extern "C" JNIEXPORT void ENTRY(presentBuffer)(JNIEnv* env, jclass, jlong p, jint slot) {
    present(env, p, slot, 1);
}

extern "C" JNIEXPORT void ENTRY(presentImmediate)(JNIEnv* env, jclass, jlong p, jint slot) {
    present(env, p, slot, 0);
}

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
    auto d = device(p);
    if (d->target) {
        d->target->SetRoot(nullptr);
        d->composition->Commit();
    }
    delete device(p);
}
