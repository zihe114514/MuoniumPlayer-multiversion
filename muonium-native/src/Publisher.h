struct Publisher {
    HWND window{};
    HANDLE exclusive{};
    Controls smtc{nullptr};
    Controls::ButtonPressed_revoker button;
    Controls::PlaybackPositionChangeRequested_revoker seek;
    wstring display=L"MuoniumPlayer",icon;
    void close() noexcept {
        button.revoke(); seek.revoke();
        try { if(smtc) smtc.IsEnabled(false); } catch(...){OutputDebugStringW(L"SMTC disable failed");}
        smtc=nullptr;
        if(window) DestroyWindow(exchange(window,nullptr));
        if(exclusive) CloseHandle(exchange(exclusive,nullptr));
    }
    ~Publisher(){close();}
    bool open(shared_ptr<Events> e){
        if(smtc) return true;
        exclusive=CreateMutexW(nullptr,FALSE,L"Local\\MuoniumSmtcWatcher.Publisher");
        if(!exclusive) throw_last_error();
        if(GetLastError()==ERROR_ALREADY_EXISTS){close();return false;}
        try {
            window=CreateWindowExW(WS_EX_TOOLWINDOW,L"STATIC",display.c_str(),WS_POPUP,
                0,0,1,1,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);
            if(!window) throw_last_error();
            com_ptr<IPropertyStore> store;
            check_hresult(SHGetPropertyStoreForWindow(window,IID_PPV_ARGS(store.put())));
            PROPVARIANT pv{};
            pv.vt=VT_LPWSTR;
            pv.pwszVal=const_cast<wchar_t*>(L"MuoniumPlayer.SMTC");
            check_hresult(store->SetValue(PKEY_AppUserModel_ID,pv));
            check_hresult(store->Commit());
            auto factory=get_activation_factory<Controls,ISystemMediaTransportControlsInterop>();
            check_hresult(factory->GetForWindow(window,guid_of<Controls>(),put_abi(smtc)));
            smtc.IsPlayEnabled(true); smtc.IsPauseEnabled(true); smtc.IsStopEnabled(true);
            smtc.IsNextEnabled(true); smtc.IsPreviousEnabled(true);
            button=smtc.ButtonPressed(auto_revoke,[e](auto&&,auto const& args) noexcept {
                try{
                    using B=SystemMediaTransportControlsButton;
                    switch(args.Button()){
                        case B::Play:e->push(-1);break;
                        case B::Pause:e->push(-2);break;
                        case B::Stop:e->push(-3);break;
                        case B::Next:e->push(-4);break;
                        case B::Previous:e->push(-5);break;
                        default:break;
                    }
                }catch(...){OutputDebugStringW(L"SMTC key unavailable");}
            });
            seek=smtc.PlaybackPositionChangeRequested(auto_revoke,[e](auto&&,auto const& args) noexcept {
                try{e->push(max<int64_t>(0,args.RequestedPlaybackPosition().count()/10000)+1);}
                catch(...){OutputDebugStringW(L"SMTC position unavailable");}
            });
            smtc.IsEnabled(true);
            return true;
        } catch(...){close(); throw;}
    }
    bool apply(wstring const& key,wstring const& data,int64_t a,int64_t b,jbyteArray image,JNIEnv* env,shared_ptr<Events> e){
        if(key==L"pubOff"){close();return true;}
        if(key==L"pubOn") return open(e);
        if(key==L"pubIcon"){
            icon=data;
            auto path=L"Software\\Classes\\AppUserModelId\\MuoniumPlayer.SMTC";
            auto write=[&](auto name,wstring const& value){
                auto hr=RegSetKeyValueW(HKEY_CURRENT_USER,path,name,REG_SZ,value.c_str(),DWORD((value.size()+1)*2));
                check_hresult(HRESULT_FROM_WIN32(hr));
            };
            write(L"DisplayName",display);
            if(!icon.empty()) write(L"IconUri",icon);
            return true;
        }
        if(!smtc) return false;
        if(key==L"pubState"){
            smtc.PlaybackStatus(data==L"Playing"?MediaPlaybackStatus::Playing:
                data==L"Paused"?MediaPlaybackStatus::Paused:MediaPlaybackStatus::Stopped);
        }else if(key==L"pubTime"){
            if(a<0||b<0||max(a,b)>INT64_MAX/10000) return false;
            SystemMediaTransportControlsTimelineProperties tl;
            tl.StartTime({}); tl.MinSeekTime({});
            tl.EndTime(chrono::milliseconds(b));tl.MaxSeekTime(chrono::milliseconds(b));
            tl.Position(chrono::milliseconds(a));smtc.UpdateTimelineProperties(tl);
        }else{
            auto updater=smtc.DisplayUpdater();
            if(key==L"pubMeta"){
                updater.Type(MediaPlaybackType::Music);
                auto props=updater.MusicProperties();
                size_t offset=0;
                auto field=[&]{
                    auto end=data.find(wchar_t(0),offset);
                    if(end==wstring::npos) throw hresult_invalid_argument();
                    auto str=data.substr(offset,end-offset); offset=end+1; return hstring(str);
                };
                props.Title(field()); props.Artist(field()); props.AlbumTitle(field()); props.AlbumArtist(field());
            }else if(key==L"pubArt"){
                if(!image) updater.Thumbnail(nullptr);
                else{
                    vector<uint8_t> bytes(env->GetArrayLength(image));
                    env->GetByteArrayRegion(image,0,jsize(bytes.size()),reinterpret_cast<jbyte*>(bytes.data()));
                    InMemoryRandomAccessStream stream;
                    DataWriter writer(stream);
                    writer.WriteBytes(bytes);awaitResult(writer.StoreAsync());writer.DetachStream();
                    stream.Seek(0);
                    updater.Thumbnail(RandomAccessStreamReference::CreateFromStream(stream));
                }
            }else return false;
            updater.Update();
        }
        return true;
    }
};
