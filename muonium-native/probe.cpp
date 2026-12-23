#include <jni.h>
#include <windows.h>
#include <roapi.h>
#include <winstring.h>
#include <mmdeviceapi.h>
#include <systemmediatransportcontrolsinterop.h>
#include <wrl/client.h>

namespace {
using Microsoft::WRL::ComPtr;

template<typename T, size_t N>
HRESULT factory(const wchar_t (&name)[N]) noexcept {
    HSTRING_HEADER header{};
    HSTRING id{};
    auto hr = WindowsCreateStringReference(name, N - 1, &header, &id);
    if (FAILED(hr)) return hr;
    ComPtr<T> result;
    return RoGetActivationFactory(id, IID_PPV_ARGS(result.GetAddressOf()));
}

HRESULT endpoint() noexcept {
    ComPtr<IMMDeviceEnumerator> devices;
    auto hr = CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_INPROC_SERVER,
                               IID_PPV_ARGS(devices.GetAddressOf()));
    if (FAILED(hr)) return hr;
    ComPtr<IMMDevice> output;
    return devices->GetDefaultAudioEndpoint(eRender, eMultimedia, output.GetAddressOf());
}
}

// Called on a dedicated Java worker. Each capability has an independent HRESULT.
extern "C" JNIEXPORT jintArray JNICALL
Java_com_muoniumplayer_core_ncm_music_SmtcProbe_detect(JNIEnv* env, jclass) noexcept {
    const auto init = RoInitialize(RO_INIT_MULTITHREADED);
    jint status[] = {init, E_PENDING, E_PENDING, E_PENDING};
    if (SUCCEEDED(init)) {
        status[1] = factory<ISystemMediaTransportControlsInterop>(
            L"Windows.Media.SystemMediaTransportControls");
        status[2] = factory<IUnknown>(
            L"Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager");
        status[3] = endpoint();
        RoUninitialize();
    }
    auto result = env->NewIntArray(4);
    if (result) env->SetIntArrayRegion(result, 0, 4, status);
    return result;
}
