static bool matches(DWORD pid,hstring const& id){
    if(!pid || pid==GetCurrentProcessId() || id.empty()) return false;
    HANDLE process=OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,FALSE,pid);
    if(!process) return false;
    wchar_t path[32768]{},app[512]{};
    DWORD len=32768; UINT32 size=512;
    bool exact=GetApplicationUserModelId(process,&size,app)==ERROR_SUCCESS && !_wcsicmp(app,id.c_str());
    bool found=QueryFullProcessImageNameW(process,0,path,&len);
    CloseHandle(process);
    if(exact || !found) return exact;
    wstring name=path;
    if(!_wcsicmp(name.c_str(),id.c_str())) return true;
    name.erase(0,name.find_last_of(L"\\/")+1);
    wstring target(id);
    target.erase(0,target.find_last_of(L"\\/")+1);
    if(target.find(L'!')!=wstring::npos) target.resize(target.find(L'!'));
    if(!target.ends_with(L".exe")) target+=L".exe";
    return !_wcsicmp(name.c_str(),target.c_str());
}
static pair<float,DWORD> volume(hstring const& id,float requested){
    pair<float,DWORD> result{-1.f,0u};
    com_ptr<IMMDeviceEnumerator> devices;
    com_ptr<IMMDevice> device;
    com_ptr<IAudioSessionManager2> manager;
    com_ptr<IAudioSessionEnumerator> sessions;
    int count=0;
    if(FAILED(CoCreateInstance(__uuidof(MMDeviceEnumerator),nullptr,CLSCTX_INPROC_SERVER,
        IID_PPV_ARGS(devices.put()))) ||
        FAILED(devices->GetDefaultAudioEndpoint(eRender,eMultimedia,device.put())) ||
        FAILED(device->Activate(__uuidof(IAudioSessionManager2),CLSCTX_ALL,nullptr,manager.put_void())) ||
        FAILED(manager->GetSessionEnumerator(sessions.put())) || FAILED(sessions->GetCount(&count))) return result;
    for(int i=0;i<count;i++){
        com_ptr<IAudioSessionControl> base;
        if(FAILED(sessions->GetSession(i,base.put())) || !base) continue;
        auto session=base.try_as<IAudioSessionControl2>();
        DWORD pid=0;
        if(!session || session->GetProcessId(&pid)!=S_OK || !matches(pid,id)) continue;
        auto slider=base.try_as<ISimpleAudioVolume>();
        if(!slider) continue;
        if(requested>=0 && FAILED(slider->SetMasterVolume(clamp(requested,0.f,1.f),nullptr))) continue;
        float level;
        if(SUCCEEDED(slider->GetMasterVolume(&level))) result={level,pid};
    }
    return result;
}
