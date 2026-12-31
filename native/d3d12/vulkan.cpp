// The Vulkan loader is optional. A GL or Direct3D-only client must be able to
// load this DLL even on a machine with no Vulkan installation.
#define VK_NO_PROTOTYPES
#include <windows.h>
#include <d3d12.h>
#include <dxgi1_4.h>
#include <wrl/client.h>
#include <vulkan/vulkan_core.h>
#include <vulkan/vulkan_win32.h>
#include <jni.h>
#include <array>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

namespace {
constexpr uint32_t slots = 3;
constexpr VkFormat format = VK_FORMAT_R8G8B8A8_UNORM;
constexpr VkImageUsageFlags usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT
        | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
constexpr auto imageHandle = VK_EXTERNAL_MEMORY_HANDLE_TYPE_D3D12_RESOURCE_BIT;
constexpr auto fenceHandle = VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_D3D12_FENCE_BIT;
constexpr const char* extensions[] = { VK_KHR_EXTERNAL_MEMORY_WIN32_EXTENSION_NAME,
                                        VK_KHR_EXTERNAL_SEMAPHORE_WIN32_EXTENSION_NAME };

template<typename T> T info(VkStructureType type) {
    T value{};
    value.sType = type;
    return value;
}

template<typename T, typename F> T proc(F address, const char* name) {
    if (!address) throw std::runtime_error(std::string("Vulkan missing ") + name);
    static_assert(sizeof(T) == sizeof(F));
    T result;
    std::memcpy(&result, &address, sizeof(result));
    return result;
}

void check(VkResult result, const char* operation) {
    if (result != VK_SUCCESS) throw std::runtime_error(std::string(operation) + " VkResult=" + std::to_string(result));
}

struct Texture {
    VkImage image{};
    VkDeviceMemory memory{};
    VkCommandBuffer acquire{}, release{};
};

// No LWJGL handles or game queues. This object and its Skia context belong to
// one presentation thread for one framebuffer size. Imported handles are borrowed.
class Renderer {
    HMODULE loader{};
    VkCommandPool pool{};
    VkSemaphore written{}, consumed{};
    std::array<Texture, slots> images{};
    PFN_vkDestroyInstance destroyInstance{};
    PFN_vkDestroyDevice destroyDevice{};
    PFN_vkDestroySemaphore destroySemaphore{};
    PFN_vkDestroyCommandPool destroyPool{};
    PFN_vkDestroyImage destroyImage{};
    PFN_vkFreeMemory freeMemory{};
    PFN_vkDeviceWaitIdle waitIdle{};
    PFN_vkQueueSubmit queueSubmit{};
    uint64_t sequence{};
    int active = -1;
    bool drained = false;

public:
    PFN_vkGetInstanceProcAddr instanceProc{};
    PFN_vkGetDeviceProcAddr deviceProc{};
    VkInstance instance{};
    VkPhysicalDevice physical{};
    VkDevice device{};
    VkQueue queue{};
    uint32_t family{};

    ~Renderer() {
        if (device) {
            if (!drained && waitIdle) waitIdle(device);
            if (pool) destroyPool(device, pool, nullptr);
            for (auto& t : images) {
                if (t.image) destroyImage(device, t.image, nullptr);
                if (t.memory) freeMemory(device, t.memory, nullptr);
            }
            if (written) destroySemaphore(device, written, nullptr);
            if (consumed) destroySemaphore(device, consumed, nullptr);
            if (destroyDevice) destroyDevice(device, nullptr);
        }
        if (instance && destroyInstance) destroyInstance(instance, nullptr);
        if (loader) FreeLibrary(loader);
    }

#define INST(fn) proc<PFN_##fn>(instanceProc(instance, #fn), #fn)
#define GPU(fn) proc<PFN_##fn>(deviceProc(device, #fn), #fn)
    // On hybrid systems the default D3D device can be different from the only
    // Vulkan device capable of importing both resources. Choose before allocating
    // any textures or an HWND target. Retain this instance through presentation.
    jlong prepare(jlong preferred, uint32_t w, uint32_t h) {
        loader = LoadLibraryExW(L"vulkan-1.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
        if (!loader) throw std::runtime_error("Missing system Vulkan loader");
        instanceProc = proc<PFN_vkGetInstanceProcAddr>(GetProcAddress(loader, "vkGetInstanceProcAddr"), "vkGetInstanceProcAddr");
        auto application = info<VkApplicationInfo>(VK_STRUCTURE_TYPE_APPLICATION_INFO);
        application.pApplicationName = "MuoniumPlayer";
        application.apiVersion = VK_API_VERSION_1_2;
        auto setup = info<VkInstanceCreateInfo>(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO);
        setup.pApplicationInfo = &application;
        check(INST(vkCreateInstance)(&setup, nullptr, &instance), "Create UI instance");
        destroyInstance = INST(vkDestroyInstance);
        auto enumerate = INST(vkEnumeratePhysicalDevices);
        uint32_t count = 0;
        check(enumerate(instance, &count, nullptr), "Vulkan device count");
        std::vector<VkPhysicalDevice> devices(count);
        check(enumerate(instance, &count, devices.data()), "Vulkan devices");
        Microsoft::WRL::ComPtr<IDXGIFactory4> factory;
        if (FAILED(CreateDXGIFactory1(IID_PPV_ARGS(&factory)))) throw std::runtime_error("Vulkan DXGI factory");
        struct Candidate { VkPhysicalDevice gpu; jlong luid; };
        std::vector<Candidate> candidates;
        for (uint32_t i = 0; i < count; ++i) {
            auto id = info<VkPhysicalDeviceIDProperties>(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ID_PROPERTIES);
            auto props = info<VkPhysicalDeviceProperties2>(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2);
            props.pNext = &id;
            INST(vkGetPhysicalDeviceProperties2)(devices[i], &props);
            if (!id.deviceLUIDValid || id.deviceNodeMask != 1 || props.properties.apiVersion < VK_API_VERSION_1_2)
                continue;
            jlong luid{};
            static_assert(sizeof(luid) == VK_LUID_SIZE && sizeof(luid) == sizeof(LUID));
            std::memcpy(&luid, id.deviceLUID, sizeof(luid));
            if (!luid) continue;
            candidates.push_back({devices[i], luid});
            if (luid == preferred) std::swap(candidates.front(), candidates.back());
        }
        std::string reason = "No Vulkan 1.2 device with a Win32 LUID";
        for (const auto& candidate : candidates) {
            LUID id{};
            std::memcpy(&id, &candidate.luid, sizeof(id));
            Microsoft::WRL::ComPtr<IDXGIAdapter1> adapter;
            if (FAILED(factory->EnumAdapterByLuid(id, IID_PPV_ARGS(&adapter)))
                    || FAILED(D3D12CreateDevice(adapter.Get(), D3D_FEATURE_LEVEL_11_0, __uuidof(ID3D12Device), nullptr))) {
                reason = "Vulkan LUID has no compatible D3D12 adapter";
                continue;
            }
            physical = candidate.gpu;
            try {
                verifyAdapter(w, h);
                return candidate.luid;
            } catch (const std::runtime_error& unavailable) {
                reason = unavailable.what();
            }
        }
        throw std::runtime_error(reason);
    }

    void verifyAdapter(uint32_t w, uint32_t h) {
        auto enumerate = INST(vkEnumerateDeviceExtensionProperties);
        uint32_t count = 0;
        check(enumerate(physical, nullptr, &count, nullptr), "UI device extension count");
        std::vector<VkExtensionProperties> available(count);
        check(enumerate(physical, nullptr, &count, available.data()), "UI device extensions");
        for (auto required : extensions) {
            bool found = false;
            for (uint32_t i = 0; i < count; ++i)
                if (!std::strcmp(required, available[i].extensionName)) { found = true; break; }
            if (!found) throw std::runtime_error(std::string("Vulkan missing ") + required);
        }
        auto queueInfo = INST(vkGetPhysicalDeviceQueueFamilyProperties);
        queueInfo(physical, &count, nullptr);
        std::vector<VkQueueFamilyProperties> queues(count);
        queueInfo(physical, &count, queues.data());
        for (family = 0; family < count; ++family)
            if (queues[family].queueCount && (queues[family].queueFlags & VK_QUEUE_GRAPHICS_BIT)) break;
        if (family == count) throw std::runtime_error("Missing Vulkan graphics queue");
        auto timeline = info<VkPhysicalDeviceTimelineSemaphoreFeatures>(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_TIMELINE_SEMAPHORE_FEATURES);
        auto features = info<VkPhysicalDeviceFeatures2>(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2);
        features.pNext = &timeline;
        INST(vkGetPhysicalDeviceFeatures2)(physical, &features);
        if (!timeline.timelineSemaphore) throw std::runtime_error("Missing Vulkan timeline semaphores");
        verifyInterop(w, h);
    }

    void open(uint32_t w, uint32_t h, const jlong* handles) {
        if (!physical || device) throw std::runtime_error("Invalid Vulkan setup sequence");
        auto timeline = info<VkPhysicalDeviceTimelineSemaphoreFeatures>(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_TIMELINE_SEMAPHORE_FEATURES);
        timeline.timelineSemaphore = VK_TRUE;
        float priority = 1;
        auto q = info<VkDeviceQueueCreateInfo>(VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO);
        q.queueFamilyIndex = family;
        q.queueCount = 1;
        q.pQueuePriorities = &priority;
        auto create = info<VkDeviceCreateInfo>(VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO);
        create.pNext = &timeline;
        create.queueCreateInfoCount = 1;
        create.pQueueCreateInfos = &q;
        create.enabledExtensionCount = 2;
        create.ppEnabledExtensionNames = extensions;
        deviceProc = INST(vkGetDeviceProcAddr);
        check(INST(vkCreateDevice)(physical, &create, nullptr, &device), "Create UI Vulkan device");
        destroyDevice = GPU(vkDestroyDevice);
        destroySemaphore = GPU(vkDestroySemaphore);
        destroyPool = GPU(vkDestroyCommandPool);
        destroyImage = GPU(vkDestroyImage);
        freeMemory = GPU(vkFreeMemory);
        waitIdle = GPU(vkDeviceWaitIdle);
        queueSubmit = GPU(vkQueueSubmit);
        GPU(vkGetDeviceQueue)(device, family, 0, &queue);
        auto poolInfo = info<VkCommandPoolCreateInfo>(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO);
        poolInfo.queueFamilyIndex = family;
        check(GPU(vkCreateCommandPool)(device, &poolInfo, nullptr, &pool), "Create UI command pool");
        importFence(written, handles[0]);
        importFence(consumed, handles[1]);
        for (uint32_t i = 0; i < slots; ++i) {
            Texture& t = images[i];
            importImage(t, w, h, handles[i + 2]);
            barrier(t.image, t.acquire, true);
            barrier(t.image, t.release, false);
        }
    }

    void verifyInterop(uint32_t width, uint32_t height) {
        auto type = info<VkSemaphoreTypeCreateInfo>(VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO);
        type.semaphoreType = VK_SEMAPHORE_TYPE_TIMELINE;
        auto fence = info<VkPhysicalDeviceExternalSemaphoreInfo>(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_SEMAPHORE_INFO);
        fence.pNext = &type;
        fence.handleType = fenceHandle;
        auto props = info<VkExternalSemaphoreProperties>(VK_STRUCTURE_TYPE_EXTERNAL_SEMAPHORE_PROPERTIES);
        INST(vkGetPhysicalDeviceExternalSemaphoreProperties)(physical, &fence, &props);
        if (!(props.externalSemaphoreFeatures & VK_EXTERNAL_SEMAPHORE_FEATURE_IMPORTABLE_BIT))
            throw std::runtime_error("Vulkan cannot import D3D12 fences");

        auto handle = info<VkPhysicalDeviceExternalImageFormatInfo>(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_IMAGE_FORMAT_INFO);
        handle.handleType = imageHandle;
        auto image = info<VkPhysicalDeviceImageFormatInfo2>(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2);
        image.pNext = &handle;
        image.type = VK_IMAGE_TYPE_2D;
        image.format = format;
        image.tiling = VK_IMAGE_TILING_OPTIMAL;
        image.usage = usage;
        auto ext = info<VkExternalImageFormatProperties>(VK_STRUCTURE_TYPE_EXTERNAL_IMAGE_FORMAT_PROPERTIES);
        auto supported = info<VkImageFormatProperties2>(VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2);
        supported.pNext = &ext;
        check(INST(vkGetPhysicalDeviceImageFormatProperties2)(physical, &image, &supported), "Vulkan shared RGBA8");
        if (!(ext.externalMemoryProperties.externalMemoryFeatures & VK_EXTERNAL_MEMORY_FEATURE_IMPORTABLE_BIT)
                || supported.imageFormatProperties.maxExtent.width < width || supported.imageFormatProperties.maxExtent.height < height)
            throw std::runtime_error("Vulkan cannot import D3D12 UI image");
    }

    void importFence(VkSemaphore& semaphore, jlong handle) {
        auto type = info<VkSemaphoreTypeCreateInfo>(VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO);
        type.semaphoreType = VK_SEMAPHORE_TYPE_TIMELINE;
        auto create = info<VkSemaphoreCreateInfo>(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
        create.pNext = &type;
        check(GPU(vkCreateSemaphore)(device, &create, nullptr, &semaphore), "Create UI semaphore");
        auto share = info<VkImportSemaphoreWin32HandleInfoKHR>(VK_STRUCTURE_TYPE_IMPORT_SEMAPHORE_WIN32_HANDLE_INFO_KHR);
        share.semaphore = semaphore;
        share.handleType = fenceHandle;
        share.handle = reinterpret_cast<HANDLE>(handle);
        check(GPU(vkImportSemaphoreWin32HandleKHR)(device, &share), "Import D3D12 UI fence");
    }

    void importImage(Texture& t, uint32_t w, uint32_t h, jlong handle) {
        auto external = info<VkExternalMemoryImageCreateInfo>(VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO);
        external.handleTypes = imageHandle;
        auto image = info<VkImageCreateInfo>(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO);
        image.pNext = &external;
        image.imageType = VK_IMAGE_TYPE_2D;
        image.format = format;
        image.extent = {w, h, 1};
        image.mipLevels = image.arrayLayers = 1;
        image.samples = VK_SAMPLE_COUNT_1_BIT;
        image.tiling = VK_IMAGE_TILING_OPTIMAL;
        image.usage = usage;
        image.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        image.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        check(GPU(vkCreateImage)(device, &image, nullptr, &t.image), "Create UI image");

        VkMemoryRequirements requirements{};
        GPU(vkGetImageMemoryRequirements)(device, t.image, &requirements);
        auto supported = info<VkMemoryWin32HandlePropertiesKHR>(VK_STRUCTURE_TYPE_MEMORY_WIN32_HANDLE_PROPERTIES_KHR);
        auto nt = reinterpret_cast<HANDLE>(handle);
        check(GPU(vkGetMemoryWin32HandlePropertiesKHR)(device, imageHandle, nt, &supported), "Query D3D12 memory");
        auto mask = supported.memoryTypeBits & requirements.memoryTypeBits;
        if (!mask) throw std::runtime_error("No compatible Vulkan image memory type");
        VkPhysicalDeviceMemoryProperties properties{};
        INST(vkGetPhysicalDeviceMemoryProperties)(physical, &properties);
        uint32_t chosen = VK_MAX_MEMORY_TYPES;
        for (uint32_t i = 0; i < properties.memoryTypeCount; ++i) {
            if (!(mask & (1u << i))) continue;
            if (chosen == VK_MAX_MEMORY_TYPES) chosen = i;
            if (properties.memoryTypes[i].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) {
                chosen = i;
                break;
            }
        }
        if (chosen == VK_MAX_MEMORY_TYPES) throw std::runtime_error("Missing Vulkan heap");
        auto dedicated = info<VkMemoryDedicatedAllocateInfo>(VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO);
        dedicated.image = t.image;
        auto shared = info<VkImportMemoryWin32HandleInfoKHR>(VK_STRUCTURE_TYPE_IMPORT_MEMORY_WIN32_HANDLE_INFO_KHR);
        shared.pNext = &dedicated;
        shared.handleType = imageHandle;
        shared.handle = nt;
        auto allocation = info<VkMemoryAllocateInfo>(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO);
        allocation.pNext = &shared;
        allocation.allocationSize = requirements.size;
        allocation.memoryTypeIndex = chosen;
        check(GPU(vkAllocateMemory)(device, &allocation, nullptr, &t.memory), "Import D3D12 UI memory");
        check(GPU(vkBindImageMemory)(device, t.image, t.memory, 0), "Bind D3D12 UI memory");
    }

    void barrier(VkImage image, VkCommandBuffer& command, bool acquire) {
        auto allocate = info<VkCommandBufferAllocateInfo>(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO);
        allocate.commandPool = pool;
        allocate.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        allocate.commandBufferCount = 1;
        check(GPU(vkAllocateCommandBuffers)(device, &allocate, &command), "Allocate UI transition");
        auto record = info<VkCommandBufferBeginInfo>(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        check(GPU(vkBeginCommandBuffer)(command, &record), "Begin UI transition");
        auto b = info<VkImageMemoryBarrier>(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER);
        b.image = image;
        b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        // The entire surface is cleared before every replay. No old contents are loaded.
        b.oldLayout = acquire ? VK_IMAGE_LAYOUT_UNDEFINED : VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
        b.newLayout = acquire ? VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL : VK_IMAGE_LAYOUT_GENERAL;
        b.srcQueueFamilyIndex = acquire ? VK_QUEUE_FAMILY_EXTERNAL : family;
        b.dstQueueFamilyIndex = acquire ? family : VK_QUEUE_FAMILY_EXTERNAL;
        b.srcAccessMask = acquire ? 0 : VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
        b.dstAccessMask = acquire ? VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT : 0;
        GPU(vkCmdPipelineBarrier)(command,
            acquire ? VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT : VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
            acquire ? VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT : VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
            0, 0, nullptr, 0, nullptr, 1, &b);
        check(GPU(vkEndCommandBuffer)(command), "Finish UI transition");
    }
#undef GPU
#undef INST

    VkImage image(uint32_t index) const { return images[index].image; }

    uint64_t transfer(int index, bool acquire, uint64_t value) {
        if (drained || index < 0 || static_cast<uint32_t>(index) >= slots || active != (acquire ? -1 : index))
            throw std::runtime_error("Invalid Vulkan UI transfer");
        auto submit = info<VkSubmitInfo>(VK_STRUCTURE_TYPE_SUBMIT_INFO);
        auto timeline = info<VkTimelineSemaphoreSubmitInfo>(VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO);
        VkPipelineStageFlags stages = VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
        submit.commandBufferCount = 1;
        if (acquire) {
            submit.pCommandBuffers = &images[index].acquire;
            if (value) {
                submit.pNext = &timeline;
                submit.waitSemaphoreCount = timeline.waitSemaphoreValueCount = 1;
                submit.pWaitSemaphores = &consumed;
                submit.pWaitDstStageMask = &stages;
                timeline.pWaitSemaphoreValues = &value;
            }
        } else {
            submit.pCommandBuffers = &images[index].release;
            submit.pNext = &timeline;
            submit.signalSemaphoreCount = timeline.signalSemaphoreValueCount = 1;
            submit.pSignalSemaphores = &written;
            value = ++sequence;
            timeline.pSignalSemaphoreValues = &value;
        }
        check(queueSubmit(queue, 1, &submit, VK_NULL_HANDLE), "Submit Vulkan UI transition");
        active = acquire ? index : -1;
        return value;
    }

    void drain() {
        if (!drained) {
            check(waitIdle(device), "Drain Vulkan UI");
            drained = true;
        }
    }
};

template<class T> jlong ptr(T p) { return reinterpret_cast<jlong>(p); }
Renderer* renderer(jlong address) { return reinterpret_cast<Renderer*>(address); }
void fail(JNIEnv* env, const std::exception& error) {
    auto type = env->FindClass("java/lang/IllegalStateException");
    if (type) env->ThrowNew(type, error.what());
}
} // namespace

#define ENTRY(name) JNICALL Java_com_muoniumplayer_compat_d3d12_VulkanOutput_##name
extern "C" JNIEXPORT jlongArray ENTRY(prepare)(JNIEnv* env, jclass, jlong preferred, jint w, jint h) {
    try {
        if (w <= 0 || h <= 0 || w > 16384 || h > 16384)
            throw std::runtime_error("Invalid Vulkan UI dimensions");
        auto owner = std::make_unique<Renderer>();
        jlong data[] = {ptr(owner.get()), owner->prepare(preferred, w, h)};
        auto result = env->NewLongArray(2);
        if (result) {
            env->SetLongArrayRegion(result, 0, 2, data);
            if (!env->ExceptionCheck()) owner.release();
        }
        return result;
    } catch (const std::exception& error) { fail(env, error); return nullptr; }
}

extern "C" JNIEXPORT jlongArray ENTRY(bind)(JNIEnv* env, jclass, jlong pointer, jint w, jint h, jlongArray source) {
    try {
        if (!source || env->GetArrayLength(source) != slots + 2 || w <= 0 || h <= 0)
            throw std::runtime_error("Invalid Vulkan UI configuration");
        jlong handles[slots + 2];
        env->GetLongArrayRegion(source, 0, slots + 2, handles);
        if (env->ExceptionCheck()) return nullptr;
        auto* owner = renderer(pointer);
        owner->open(w, h, handles);
        jlong data[] = {
            pointer, ptr(owner->instance), ptr(owner->physical), ptr(owner->device), ptr(owner->queue),
            owner->family, ptr(owner->instanceProc), ptr(owner->deviceProc), VK_API_VERSION_1_2,
            VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, format, usage,
            ptr(owner->image(0)), ptr(owner->image(1)), ptr(owner->image(2))
        };
        constexpr jsize n = sizeof(data) / sizeof(data[0]);
        auto result = env->NewLongArray(n);
        if (!result) return nullptr;
        env->SetLongArrayRegion(result, 0, n, data);
        return result;
    } catch (const std::exception& error) { fail(env, error); return nullptr; }
}

extern "C" JNIEXPORT jlong ENTRY(transfer)(JNIEnv* env, jclass, jlong p, jint i, jboolean acquire, jlong value) {
    try { return static_cast<jlong>(renderer(p)->transfer(i, acquire, value)); }
    catch (const std::exception& error) { fail(env, error); return 0; }
}

extern "C" JNIEXPORT void ENTRY(drain)(JNIEnv* env, jclass, jlong p) {
    try { renderer(p)->drain(); }
    catch (const std::exception& error) { fail(env, error); }
}

extern "C" JNIEXPORT void ENTRY(destroy)(JNIEnv*, jclass, jlong p) {
    delete renderer(p);
}
