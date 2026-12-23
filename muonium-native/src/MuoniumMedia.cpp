#include <jni.h>
#include <windows.h>
#include <appmodel.h>
#include <winrt/Windows.Foundation.Collections.h>
#include <winrt/Windows.Media.Control.h>
#include <winrt/Windows.Media.h>
#include <winrt/Windows.Storage.Streams.h>
#include <systemmediatransportcontrolsinterop.h>
#include <mmdeviceapi.h>
#include <audiopolicy.h>
#include <shobjidl.h>
#include <propkey.h>
#include <deque>
#include <mutex>
#include <atomic>
#include <memory>
#include <string>
#include <chrono>
using namespace winrt;
using namespace Windows::Media;
using namespace Windows::Media::Control;
using namespace Windows::Storage::Streams;
using namespace std::chrono_literals;
using Manager=GlobalSystemMediaTransportControlsSessionManager;
using Session=GlobalSystemMediaTransportControlsSession;
using Status=GlobalSystemMediaTransportControlsSessionPlaybackStatus;
using Controls=SystemMediaTransportControls;
using namespace std;
template<class T> auto awaitResult(T op) {
    if(op.wait_for(1500ms)==Windows::Foundation::AsyncStatus::Started){
        op.Cancel();
        throw hresult_error(HRESULT_FROM_WIN32(ERROR_TIMEOUT));
    }
    return op.GetResults();
}
struct Events {
    atomic_bool dirty{true}, metadata{true};
    mutex lock;
    deque<int64_t> keys;
    void push(int64_t key) noexcept {
        try { lock_guard guard(lock); if(keys.size()<128) keys.push_back(key); }
        catch(...) { OutputDebugStringW(L"SMTC queue allocation failed"); }
    }
};
#include "Publisher.h"
#include "Volume.h"
struct Runtime {
    shared_ptr<Events> events=make_shared<Events>();
    Manager manager{nullptr};
    Session selected{nullptr};
    GlobalSystemMediaTransportControlsSessionMediaProperties props{nullptr};
    Manager::SessionsChanged_revoker sessions;
    Manager::CurrentSessionChanged_revoker current;
    Session::MediaPropertiesChanged_revoker media;
    Session::TimelinePropertiesChanged_revoker timeline;
    Session::PlaybackInfoChanged_revoker playback;
    Publisher publisher;
    hstring pinned;
    vector<uint8_t> cover;
    uint64_t revision=0;
    void connect(){
        if(manager) return;
        auto m=awaitResult(Manager::RequestAsync());
        if(!m) throw hresult_error(E_ACCESSDENIED);
        auto notify=[e=events](auto&&,auto&&) noexcept {e->dirty=true;};
        sessions=m.SessionsChanged(auto_revoke,notify);
        current=m.CurrentSessionChanged(auto_revoke,notify);
        manager=m;
    }
    void select(Session const& s){
        if(s==selected) return;
        media.revoke(); timeline.revoke(); playback.revoke();
        selected=nullptr; props=nullptr; cover.clear();
        if(!s) return;
        auto notify=[e=events](auto&&,auto&&) noexcept {e->dirty=true;};
        media=s.MediaPropertiesChanged(auto_revoke,[e=events](auto&&,auto&&) noexcept {
            e->metadata=true; e->dirty=true;
        });
        timeline=s.TimelinePropertiesChanged(auto_revoke,notify);
        playback=s.PlaybackInfoChanged(auto_revoke,notify);
        selected=s;
        events->metadata=true;
    }
    void refresh(){
        if(!events->metadata.exchange(false)&&props) return;
        props=nullptr; cover.clear();
        props=awaitResult(selected.TryGetMediaPropertiesAsync());
        if(!props) throw hresult_error(E_FAIL);
        ++revision;
        try {
            auto thumb=props.Thumbnail();
            if(!thumb) return;
            auto stream=awaitResult(thumb.OpenReadAsync());
            if(!stream || !stream.Size() || stream.Size()>8388608) return;
            DataReader reader(stream.GetInputStreamAt(0));
            auto size=awaitResult(reader.LoadAsync(uint32_t(stream.Size())));
            cover.resize(size); reader.ReadBytes(cover);
        } catch(hresult_error const& ex){cover.clear(); OutputDebugStringW(ex.message().c_str());}
    }
    bool command(wstring const& key,int64_t value){
        if(key==L"use") return false;
        auto s=selected;
        if(!s) return false;
        if(key==L"play") return awaitResult(s.TryPlayAsync());
        if(key==L"pause") return awaitResult(s.TryPauseAsync());
        if(key==L"stop") return awaitResult(s.TryStopAsync());
        if(key==L"toggle") return awaitResult(s.TryTogglePlayPauseAsync());
        if(key==L"next") return awaitResult(s.TrySkipNextAsync());
        if(key==L"prev") return awaitResult(s.TrySkipPreviousAsync());
        if(key==L"seek" && value>=0 && value<=INT64_MAX/10000)
            return awaitResult(s.TryChangePlaybackPositionAsync(value*10000));
        if(key==L"vol") return volume(s.SourceAppUserModelId(),float(value)/10000).first>=0;
        return false;
    }
    void snapshot(JNIEnv*,jobject);
};
static thread_local Runtime* runtime=nullptr;
#define JNI(name) Java_com_muoniumplayer_core_ncm_music_SmtcNativeBridge_##name
static void fail(JNIEnv* env) noexcept {
    if(env->ExceptionCheck()) return;
    char msg[64];
    sprintf_s(msg,"SMTC HRESULT %08x",unsigned(to_hresult().value));
    auto type=env->FindClass("java/lang/IllegalStateException");
    if(type) env->ThrowNew(type,msg);
}
extern "C" JNIEXPORT void JNICALL JNI(initialize)(JNIEnv* env,jclass) noexcept {
    if(runtime) return;
    try {
        init_apartment(apartment_type::multi_threaded);
        try { runtime=new Runtime; } catch(...){uninit_apartment(); throw;}
    } catch(...){fail(env);}
}
extern "C" JNIEXPORT void JNICALL JNI(shutdown)(JNIEnv*,jclass) noexcept {
    if(runtime){delete exchange(runtime,nullptr); uninit_apartment();}
}
static wstring readString(JNIEnv* env,jstring str){
    if(!str) return {};
    wstring out(env->GetStringLength(str),0);
    if(!out.empty()) env->GetStringRegion(str,0,jsize(out.size()),reinterpret_cast<jchar*>(out.data()));
    return out;
}
extern "C" JNIEXPORT jboolean JNICALL JNI(command)(JNIEnv* env,jclass,jstring name,jstring arg,jlong a,jlong b,jbyteArray image) noexcept {
    try {
        if(!runtime) return false;
        auto key=readString(env,name), data=readString(env,arg);
        if(key==L"detach"){runtime->select(nullptr); return true;}
        if(key==L"use"){runtime->pinned=data; runtime->events->dirty=true; return true;}
        if(key.starts_with(L"pub")) return runtime->publisher.apply(key,data,a,b,image,env,runtime->events);
        runtime->events->dirty=true;
        return runtime->command(key,a);
    } catch(...){fail(env);return false;}
}
extern "C" JNIEXPORT jlong JNICALL JNI(pump)(JNIEnv*,jclass) noexcept {
    if(!runtime) return 0;
    MSG msg{};
    while(PeekMessageW(&msg,nullptr,0,0,PM_REMOVE)){TranslateMessage(&msg); DispatchMessageW(&msg);}
    auto& e=*runtime->events;
    lock_guard guard(e.lock);
    if(e.keys.empty()) return 0;
    auto k=e.keys.front(); e.keys.pop_front(); return k;
}
extern "C" JNIEXPORT jboolean JNICALL JNI(snapshot)(JNIEnv* env,jclass,jobject buf,jboolean force) noexcept {
    try {
        if(!runtime || (!runtime->events->dirty.exchange(false)&&!force)) return false;
        runtime->snapshot(env,buf); return true;
    }catch(...){fail(env);return false;}
}
extern "C" JNIEXPORT jbyteArray JNICALL JNI(art)(JNIEnv* env,jclass) noexcept {
    if(!runtime || runtime->cover.empty()) return nullptr;
    auto& bytes=runtime->cover;
    auto out=env->NewByteArray(jsize(bytes.size()));
    if(out) env->SetByteArrayRegion(out,0,jsize(bytes.size()),reinterpret_cast<jbyte*>(bytes.data()));
    return out;
}
struct Writer {
    char* cursor;
    int64_t remaining;
    void bytes(void const* data,size_t count){
        if(!cursor || remaining<0 || count>uint64_t(remaining)) throw hresult_error(E_BOUNDS);
        if(count) memcpy(cursor,data,count);
        cursor+=count; remaining-=count;
    }
    template<class T> void put(T value){bytes(&value,sizeof value);}
    void text(wstring_view s){put(uint32_t(s.size())); bytes(s.data(),s.size()*2);}
};
static wstring state(Status s){
    switch(s){
        case Status::Playing:return L"Playing";
        case Status::Paused:return L"Paused";
        case Status::Changing:return L"Changing";
        case Status::Opened:return L"Opened";
        case Status::Closed:return L"Closed";
        default:return L"Stopped";
    }
}
void Runtime::snapshot(JNIEnv* env,jobject buf){
    Writer w{static_cast<char*>(env->GetDirectBufferAddress(buf)),env->GetDirectBufferCapacity(buf)};
    connect();
    auto preferred=manager.GetCurrentSession();
    Session best{nullptr};
    int score=0;
    vector<wstring> summaries;
    for(auto const& s:manager.GetSessions()){
        if(!s) continue;
        try{
            auto id=s.SourceAppUserModelId();
            if(id==L"MuoniumPlayer.SMTC") continue;
            auto info=s.GetPlaybackInfo();
            if(!info) continue;
            auto status=info.PlaybackStatus();
            summaries.push_back(wstring(id)+L"|"+state(status));
            int rank=!pinned.empty() && id==pinned ? 5 : status==Status::Playing ?
                (s==selected?4:3) : s==preferred?2:1;
            if(rank>score){score=rank;best=s;}
        }catch(hresult_error const& ex){OutputDebugStringW(ex.message().c_str());}
    }
    select(best);
    w.put(uint32_t(summaries.size()));
    for(auto& summary:summaries) w.text(summary);
    if(!selected) return;
    refresh();
    auto id=selected.SourceAppUserModelId();
    auto info=selected.GetPlaybackInfo();
    auto tl=selected.GetTimelineProperties();
    if(!info || !tl) throw hresult_error(E_FAIL);
    auto controls=info.Controls();
    auto rate=info.PlaybackRate();
    auto repeat=info.AutoRepeatMode();
    auto shuffle=info.IsShuffleActive();
    auto speed=rate?rate.Value():1.;
    auto pos=tl.Position().count()/10000;
    auto duration=tl.EndTime().count()/10000;
    if(info.PlaybackStatus()==Status::Playing && tl.LastUpdatedTime().time_since_epoch().count()>0){
        auto age=chrono::duration_cast<chrono::milliseconds>(winrt::clock::now()-tl.LastUpdatedTime()).count();
        if(age>0 && age<86400000 && speed>0 && speed<100) pos+=int64_t(age*speed);
    }
    w.text(id); w.text(props.Title()); w.text(props.Artist()); w.text(props.AlbumTitle());
    w.text(props.Subtitle()); w.text(props.AlbumArtist()); w.put(int64_t(props.TrackNumber()));
    w.text(state(info.PlaybackStatus())); w.put(cover.empty()?uint64_t(0):revision);
    w.put(duration>0?min(pos,duration):pos); w.put(duration); w.put(float(speed));
    w.text(!repeat?L"":repeat.Value()==MediaPlaybackAutoRepeatMode::Track?L"Track":
        repeat.Value()==MediaPlaybackAutoRepeatMode::List?L"List":L"None");
    w.put(int32_t(shuffle&&shuffle.Value()));
    int flags=0;
    if(controls) flags=int(controls.IsPlayEnabled())|controls.IsPauseEnabled()<<1|
        controls.IsPlayPauseToggleEnabled()<<2|controls.IsNextEnabled()<<3|
        controls.IsPreviousEnabled()<<4|controls.IsPlaybackPositionEnabled()<<5;
    w.put(flags);
    auto [level,pid]=volume(id,-1);
    w.put(level); w.put(pid);
}
