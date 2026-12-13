#ifdef _WIN32
#define NOMINMAX
#include <windows.h>
#include <dxgi.h>
API int preferred_adapter(){
    IDXGIFactory* factory=nullptr;
    if(FAILED(CreateDXGIFactory(IID_IDXGIFactory,(void**)&factory)))return 0;
    int selected=0; SIZE_T best=0;
    for(UINT i=0;i<16;++i){
        IDXGIAdapter* adapter=nullptr;
        if(FAILED(factory->EnumAdapters(i,&adapter)))break;
        DXGI_ADAPTER_DESC d{};
        if(SUCCEEDED(adapter->GetDesc(&d)) && d.DedicatedVideoMemory>best){
            best=d.DedicatedVideoMemory;selected=int(i);
        }
        adapter->Release();
    }
    factory->Release();return selected;
}
#endif
