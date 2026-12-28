#include "thps3-ui.h"
#include <SDL3/SDL.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <imgui.h>
#include <backends/imgui_impl_opengl3.h>
#include <algorithm>
#include <cmath>
#include <unordered_map>
#include "app/app.h"
#include "common/menu.h"
#include "common/autosave.h"
#include "common/controls.h"
#include "common/options.h"
#include "common/stats.h"
#include "common/gpu_info.h"
#include "common/balance_cheats.h"
#include "control_transfer.h"
#include "core/input.h"
#include "host.h"

namespace thps3 {
void SetButtons(int);
void SetAxes(uint64_t);
void SetCheats(unsigned);
}

namespace thps3 { void SetGraphics(unsigned scale,unsigned aa); }
namespace thps3ui {
thread_local JNIEnv* env;
thread_local jobject view;
static int width,height,mouse=-1,device=0;
static uint64_t external=0;
static std::unordered_map<std::string,GLuint> sprites;
static game::DeviceStats stats;
static unsigned buttons=0;
static float axes[4]{};
static bool trigger[2]{};
static bool keyTrigger[2]{};
static bool initialized=false;
static jmethodID method(const char* name,const char* sig) {
    auto cls=env->GetObjectClass(view);
    auto id=env->GetMethodID(cls,name,sig);
    env->DeleteLocalRef(cls);
    return id;
}
static std::string read(jstring s) {
    if (!s) return {};
    auto bytes=env->GetStringUTFChars(s,nullptr);
    std::string text=bytes?bytes:"";
    if (bytes) env->ReleaseStringUTFChars(s,bytes);
    return text;
}
void Copy(const std::string& code) {
    env->CallVoidMethod(view,method("copy","(Ljava/lang/String;)V"),env->NewStringUTF(code.c_str()));
}
std::string Paste() {
    return read((jstring)env->CallObjectMethod(view,method("paste","()Ljava/lang/String;")));
}
void Exit() { env->CallVoidMethod(view,method("exit","()V")); }
void Navigation(bool& left,bool& right,bool& back,float& scroll) {
    left=buttons&(1<<9); right=buttons&(1<<10); back=buttons&2; scroll=axes[3];
}
static void reset() {
    touch::ResetTouchState();
    mouse=-1;
    buttons=0;
    trigger[0]=trigger[1]=keyTrigger[0]=keyTrigger[1]=false;
    std::fill_n(axes,4,0.f);
    thps3::SetButtons(-1);
    thps3::SetAxes(0);
}
static bool blocked() { return game::Opt().panel_open || controls::LayoutEdit(); }
static void send() {
    if (blocked()) return;
    auto& p=controls::Prof();
    auto& o=game::Opt();
    auto axis=[&](float v) { return int16_t(std::clamp(v*o.pad_sens/100.f,-1.f,1.f)*32767); };
    input::Pad pad{};
    pad.lx=axis(axes[0]); pad.ly=axis(o.invert_stick_y?axes[1]:-axes[1]);
    pad.rx=axis(o.invert_camera_x?-axes[2]:axes[2]);
    pad.ry=axis(o.invert_camera_y?axes[3]:-axes[3]);
    touch::Apply(0,pad);
    int mask=pad.buttons;
    for(int i=0;i<8;i++) if(pad.analog[i]) mask|=256<<i;
    for(int i=0;i<16;i++) {
        int src=p.pad[i];
        if(src==90 || src==91) {
            if(trigger[src-90] || keyTrigger[src-90]) mask|=1<<i;
        } else if(src>=0 && src<32 && (buttons&(1u<<src))) mask|=1<<i;
    }
    thps3::SetButtons(mask);
    thps3::SetAxes(uint64_t(uint16_t(pad.lx)) | uint64_t(uint16_t(pad.ly))<<16 |
                    uint64_t(uint16_t(pad.rx))<<32 | uint64_t(uint16_t(pad.ry))<<48);
}
static void load(const std::string& payload) {
    auto pos=payload.find(':');
    if(pos==std::string::npos) return;
    auto p=controls::DefaultProfile();
    auto code=payload.substr(pos+1);
    if(!code.empty() && !controls::FromCode(code,p)) return;
    if(pos==1 && payload[0]>='0' && payload[0]<='7') p.touch_theme=controls::kTouchThemes[payload[0]-'0'];
    controls::Prof()=p;
    auto& o=game::Opt();
    o.pad_sens=p.pad_sens; o.touch_cam_sens=p.touch_cam_sens;
    o.dynamic_stick=p.dynamic_stick; o.invert_stick_y=p.invert_stick_y;
    o.invert_camera_x=p.invert_camera_x; o.invert_camera_y=p.invert_camera_y;
}
}
namespace host {
void WindowPixels(int& w,int& h) {w=thps3ui::width;h=thps3ui::height;}
float VulkanGpuLoad(){return -1;}
}
namespace ui {
int LastDevice(){return thps3ui::device;}
uint64_t UiImage(const char* name) {
    auto& images=thps3ui::sprites;
    auto it=images.find(name);
    return it!=images.end()?it->second:0;
}
}
namespace input {uint64_t LastExternalActivity(){return thps3ui::external;}}
namespace game {const DeviceStats& Stats(){return thps3ui::stats;}}
namespace touch {
controls::TouchTheme CurrentTheme(){return controls::Prof().touch_theme;}
void SetTheme(controls::TouchTheme theme){controls::Prof().touch_theme=theme;}
}
namespace balance_cheats {
void SetMask(uint32_t m) {
    unsigned mask=(m&All)?7:((m&Manual?1:0)|(m&Rail?2:0)|(m&Lip?4:0));
    thps3::SetCheats(mask|(m&Special?8:0)|(m&Moon?16:0));
}
}
namespace app {
void Save() {
    using namespace thps3ui;
    auto& o=game::Opt();
    auto& p=controls::Prof();
    p.pad_sens=o.pad_sens;p.touch_cam_sens=o.touch_cam_sens;
    p.dynamic_stick=o.dynamic_stick;p.invert_stick_y=o.invert_stick_y;
    p.invert_camera_x=o.invert_camera_x;p.invert_camera_y=o.invert_camera_y;
    unsigned opts=o.show_fps|o.meter_fps<<1|o.meter_gpu<<2|o.meter_ram<<3|o.meter_bat<<4|
                  o.overlay_pos<<5|o.language<<8|o.meter_cpu<<10|o.meter_gpu_info<<11;
    unsigned scale=std::clamp(app::Get().render_percent,50u,200u);
    opts|=scale<<12|o.anti_aliasing<<20;
    thps3::SetGraphics(scale,o.anti_aliasing);
    balance_cheats::SetMask(o.cheat_mask);
    env->CallVoidMethod(view,method("save","(Ljava/lang/String;IIZ)V"),
        env->NewStringUTF(controls::ToCode(p).c_str()),int(p.touch_theme),opts,jboolean(o.autosave));
}
}

// The transparent GL surface runs independently of the Xbox display thread.
// All ImGui, control profile and touch state is confined to this GL thread.
#define UI_CALL(name) Java_com_thxc_recomp_Thps3Controls_##name
#define UI_SCOPE thps3ui::env=e; thps3ui::view=self
using namespace thps3ui;
extern "C" JNIEXPORT void JNICALL UI_CALL(init)(JNIEnv* e,jobject self,jstring payload,jint preset,jint opts,jint render,jboolean autoSave) {
    UI_SCOPE;
    if(ImGui::GetCurrentContext()) {
        // GLSurfaceView has discarded the old GL context.
        ImGui_ImplOpenGL3_Shutdown();
        ImGui::DestroyContext();
    }
    sprites.clear();
    IMGUI_CHECKVERSION();
    ImGui::CreateContext();
    touch::InitLabelFont();
    auto& io=ImGui::GetIO();
    io.IniFilename=nullptr;
    io.ConfigFlags|=ImGuiConfigFlags_NavEnableKeyboard|ImGuiConfigFlags_NavEnableGamepad|ImGuiConfigFlags_IsTouchScreen;
    io.BackendFlags|=ImGuiBackendFlags_HasGamepad;
    io.FontGlobalScale=1.6f;
    ImGui_ImplOpenGL3_Init("#version 300 es");
    game::SetGpuName((const char*)glGetString(GL_RENDERER));
    if(!initialized) {
        initialized=true;
        controls::SetLauncherPreset(preset);
        load(read(payload));
        auto& o=game::Opt();
        o.autosave=autoSave;
        autosave::SetEnabled(o.autosave);
        o.show_fps=opts&1;o.meter_fps=opts&2;o.meter_gpu=opts&4;o.meter_ram=opts&8;
        o.meter_bat=opts&16;o.overlay_pos=(opts>>5)&7;o.language=(opts>>8)&3;
        o.meter_cpu=opts&1024;o.meter_gpu_info=opts&2048;
        unsigned scale=(opts>>12)&255;
        app::Get().render_percent=scale>=50 && scale<=200 ? scale : 85;
        o.anti_aliasing=scale && ((opts>>20)&3)<=2 ? (opts>>20)&3 : game::kAaFxaa;
        if(render>=50 && render<=200) app::Get().render_percent=render;
        thps3::SetGraphics(app::Get().render_percent,o.anti_aliasing);
        control_transfer::ApplyQueued();
    }
}
extern "C" JNIEXPORT void JNICALL UI_CALL(sprite)(JNIEnv* e,jobject self,jstring name,jint w,jint h,jintArray pixels) {
    GLuint id=0;
    glGenTextures(1,&id);
    glBindTexture(GL_TEXTURE_2D,id);
    auto data=e->GetIntArrayElements(pixels,nullptr);
    for(int i=0;i<w*h;i++) {
        uint32_t v=data[i];
        data[i]=(v&0xff00ff00)|((v&255)<<16)|((v>>16)&255);
    }
    glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,data);
    e->ReleaseIntArrayElements(pixels,data,JNI_ABORT);
    glGenerateMipmap(GL_TEXTURE_2D);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR_MIPMAP_LINEAR);
    sprites[read(name)]=id;
}
extern "C" JNIEXPORT jboolean JNICALL UI_CALL(draw)(JNIEnv* e,jobject self,jint w,jint h,jfloat fps,jint battery,jint ram,jfloat temp) {
    UI_SCOPE;
    width=w;height=h;
    stats.battery=battery;stats.ram_pct=ram;stats.battery_temp=temp;
    glViewport(0,0,w,h);
    glClearColor(0,0,0,0);glClear(GL_COLOR_BUFFER_BIT);
    auto& io=ImGui::GetIO();
    io.DisplaySize=ImVec2(w,h);
    static uint64_t last=0;
    auto now=SDL_GetTicksNS();
    io.DeltaTime=std::clamp((now-last)*1e-9f,.001f,.1f); last=now;
    ImGui_ImplOpenGL3_NewFrame();
    ImGui::NewFrame();
    bool was=blocked();
    game::MenuUi(fps);
    touch::Draw();
    if(was!=blocked()) reset();
    ImGui::Render();
    ImGui_ImplOpenGL3_RenderDrawData(ImGui::GetDrawData());
    send();
    return blocked();
}
extern "C" JNIEXPORT void JNICALL UI_CALL(finger)(JNIEnv* e,jobject self,jint action,jint id,jfloat x,jfloat y) {
    UI_SCOPE;
    if(!ImGui::GetCurrentContext() || !width) return;
    device=0;
    SDL_Event event{};
    event.type=action==0?SDL_EVENT_FINGER_DOWN:action==2?SDL_EVENT_FINGER_MOTION:
               action==1?SDL_EVENT_FINGER_UP:SDL_EVENT_FINGER_CANCELED;
    event.tfinger.fingerID=id+1;
    event.tfinger.x=x;event.tfinger.y=y;
    bool gear=!controls::gamepad_connected && x*width>width-100 && y*height<100 && !controls::LayoutEdit();
    if(gear && action==0) mouse=id;
    if(!gear || action!=0) touch::OnEvent(event);
    if(action==0 && mouse<0 && game::Opt().panel_open) mouse=id;
    if(mouse==id) {
        auto& io=ImGui::GetIO();
        io.AddMouseSourceEvent(ImGuiMouseSource_TouchScreen);
        io.AddMousePosEvent(x*width,y*height);
        if(action!=2) io.AddMouseButtonEvent(0,action==0);
        if(action==1 || action==3) mouse=-1;
    }
    send();
}
extern "C" JNIEXPORT void JNICALL UI_CALL(back)(JNIEnv* e,jobject self) {
    UI_SCOPE;
    if(controls::LayoutEdit()) {
        SDL_Event event{};event.type=SDL_EVENT_KEY_DOWN;event.key.key=SDLK_AC_BACK;
        touch::OnEvent(event);
    } else if(controls::CaptureAction()>=0) controls::CaptureAction()=-1;
    else game::Opt().panel_toggle=true;
}
extern "C" JNIEXPORT void JNICALL UI_CALL(padConnected)(JNIEnv*,jobject,jboolean connected) {
    controls::gamepad_connected = connected;
    reset();
}
extern "C" JNIEXPORT void JNICALL UI_CALL(releasePad)(JNIEnv*,jobject) {reset();}
extern "C" JNIEXPORT void JNICALL UI_CALL(keyEvent)(JNIEnv* e,jobject self,jint src,jboolean down) {
    UI_SCOPE;
    if(!ImGui::GetCurrentContext()) return;
    device=1;external=SDL_GetTicks();
    if(down && controls::CaptureAction()>=0) {
        controls::Prof().pad[controls::CaptureAction()]=src;
        controls::CaptureAction()=-1;return;
    }
    if(src==90 || src==91) keyTrigger[src-90]=down;
    else if(src>=0 && src<16) {
        static constexpr ImGuiKey nav[]={ImGuiKey_GamepadFaceDown,ImGuiKey_GamepadFaceRight,
            ImGuiKey_GamepadFaceLeft,ImGuiKey_GamepadFaceUp,ImGuiKey_GamepadBack,ImGuiKey_None,
            ImGuiKey_GamepadStart,ImGuiKey_GamepadL3,ImGuiKey_GamepadR3,ImGuiKey_GamepadL1,
            ImGuiKey_GamepadR1,ImGuiKey_GamepadDpadUp,ImGuiKey_GamepadDpadDown,ImGuiKey_GamepadDpadLeft,ImGuiKey_GamepadDpadRight};
        if(src<int(std::size(nav)) && nav[src]!=ImGuiKey_None && blocked()) ImGui::GetIO().AddKeyEvent(nav[src],down);
        if(down) buttons|=1u<<src; else buttons&=~(1u<<src);
    }
    send();
}
extern "C" JNIEXPORT void JNICALL UI_CALL(sticks)(JNIEnv* e,jobject self,jfloat x,jfloat y,jfloat z,jfloat r,jfloat l,jfloat t) {
    UI_SCOPE;
    axes[0]=x;axes[1]=y;axes[2]=z;axes[3]=r;
    for(int i=0;i<2;i++) {
        bool on=(i?t:l)>.5f;
        if(on && !trigger[i] && controls::CaptureAction()>=0) {
            controls::Prof().pad[controls::CaptureAction()]=90+i; controls::CaptureAction()=-1;
        }
        trigger[i]=on;
    }
    send();
}
