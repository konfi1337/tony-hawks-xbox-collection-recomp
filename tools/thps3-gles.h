#pragma once
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <unordered_map>
#include <cstring>
#include <atomic>
#include <chrono>

// The guest thread owns EGL. The UI thread only publishes a retained window.
namespace thps3 {
static std::atomic<unsigned> graphics{85 | (1<<8)};
void SetGraphics(unsigned scale,unsigned aa) {
    graphics.store(scale | (aa<<8));
}
struct Gles {
    using Clock = std::chrono::steady_clock;
    Clock::time_point sampleStart{}, lastSwap{};
    unsigned sampleFrames = 0;
    double swapMs = 0, longestMs = 0;
    GLuint post=0, target=0, color=0, depth=0;
    int screenW=0,screenH=0,rw=0,rh=0;
    unsigned applied=0;
    void configure() {
        const unsigned requested=graphics.load();
        if (requested==applied) return;
        applied=requested;
        int scale=requested&255, aa=requested>>8;
        if (aa==2) scale=std::min(200,2*scale);
        rw=screenW*scale/100;
        rh=screenH*scale/100;
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        glDeleteFramebuffers(1,&target);
        glDeleteTextures(1,&color);
        glDeleteRenderbuffers(1,&depth);
        target=color=depth=0;
        if (scale!=100 || aa) {
            glGenFramebuffers(1,&target);
            glBindFramebuffer(GL_FRAMEBUFFER,target);
            glGenTextures(1,&color);
            glBindTexture(GL_TEXTURE_2D,color);
            glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,rw,rh);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,color,0);
            glGenRenderbuffers(1,&depth);
            glBindRenderbuffer(GL_RENDERBUFFER,depth);
            glRenderbufferStorage(GL_RENDERBUFFER,GL_DEPTH_COMPONENT24,rw,rh);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_RENDERBUFFER,depth);
            GLenum status=glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if (glGetError()!=GL_NO_ERROR || status!=GL_FRAMEBUFFER_COMPLETE) {
                __android_log_print(ANDROID_LOG_ERROR,"THPS3","Render target failed %x, using native",status);
                glBindFramebuffer(GL_FRAMEBUFFER,0);
                glDeleteFramebuffers(1,&target);
                glDeleteTextures(1,&color);
                glDeleteRenderbuffers(1,&depth);
                target=color=depth=0;
                rw=screenW;rh=screenH;aa=0;
            }
        }
        __android_log_print(ANDROID_LOG_INFO,"THPS3","render=%dx%d AA=%d",rw,rh,aa);
    }
    std::mutex lock;
    ANativeWindow* window=nullptr;
    unsigned revision=0, attached=0;
    EGLDisplay display=EGL_NO_DISPLAY;
    EGLSurface surface=EGL_NO_SURFACE;
    EGLContext context=EGL_NO_CONTEXT;
    GLuint program=0, buffer=0;
    GLint aspectLoc, modeLoc;
    struct Texture {
        GLuint id=0;
        unsigned frame=0;
        std::vector<uint8_t> bytes;
        std::array<uint32_t,256> palette{};
    };
    struct Draw {
        GLuint texture;
        unsigned address, mode, alpha;
        int first, count;
    };
    std::unordered_map<uint64_t,Texture> cache;
    unsigned frame=0;
    std::vector<Scene::Point> vertices;
    std::vector<Draw> draws;
    std::vector<uint32_t> rgba;

    void release() {
        lastSwap = {};
        sampleFrames = 0;
        longestMs = swapMs = 0;
        cache.clear();
        if (display!=EGL_NO_DISPLAY) {
            eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
            if (surface) eglDestroySurface(display,surface);
            if (context) eglDestroyContext(display,context);
            eglTerminate(display);
        }
        surface=EGL_NO_SURFACE;
        context=EGL_NO_CONTEXT;
        display=EGL_NO_DISPLAY;
    }
    bool init() {
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (!eglInitialize(display,nullptr,nullptr)) return false;
        EGLConfig config=nullptr;
        for (int samples : {0}) {
            EGLint attrs[]={EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,
                EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_DEPTH_SIZE,24,
                EGL_SAMPLE_BUFFERS,samples?1:0,EGL_SAMPLES,samples,EGL_NONE};
            EGLint n=0;
            if (eglChooseConfig(display,attrs,&config,1,&n) && n) break;
            config=nullptr;
        }
        if (!config) return false;
        EGLint attrs[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
        context=eglCreateContext(display,config,EGL_NO_CONTEXT,attrs);
        surface=eglCreateWindowSurface(display,config,window,nullptr);
        if (!context || !surface || !eglMakeCurrent(display,surface,surface,context)) return false;
        program=glCreateProgram();
        auto attach=[&](GLenum type,const char* src) {
            GLuint shader=glCreateShader(type);
            glShaderSource(shader,1,&src,nullptr);
            glCompileShader(shader);
            glAttachShader(program,shader);
            glDeleteShader(shader);
        };
        attach(GL_VERTEX_SHADER,R"(#version 300 es
layout(location=0) in vec3 point;
layout(location=1) in vec2 uv;
layout(location=2) in vec3 tint;
uniform float aspect;
out highp vec2 coord;
out mediump vec3 light;
void main(){
    float w=point.z;
    gl_Position=vec4((point.x-320.0*w)/(240.0*aspect),w-point.y/240.0,w-2.0,w);
    coord=uv;
    light=tint/128.0;
})");
        attach(GL_FRAGMENT_SHADER,R"(#version 300 es
precision highp float;
uniform sampler2D tex;
uniform int mode;
in highp vec2 coord;
in mediump vec3 light;
out vec4 color;
void main(){
    vec4 c=texture(tex,coord/vec2(textureSize(tex,0))).bgra;
    if ((mode==0 && c.a<0.375) || (mode==1 && c.a==0.0)) discard;
    color=vec4(c.rgb*light,mode==1?c.a:1.0);
})");
        glLinkProgram(program);
        GLint ok=0;
        glGetProgramiv(program,GL_LINK_STATUS,&ok);
        if (!ok) {
            char log[512]={};
            glGetProgramInfoLog(program,sizeof(log),nullptr,log);
            __android_log_print(ANDROID_LOG_ERROR,"THPS3","GL link %s",log);
            return false;
        }
        // Reuse the collection's Vulkan FXAA edge search in GLSL.
        GLuint sceneProgram=program;
        program=glCreateProgram();
        attach(GL_VERTEX_SHADER,R"(#version 300 es
out highp vec2 uv;
void main(){
    uv=vec2((gl_VertexID<<1)&2,gl_VertexID&2);
    gl_Position=vec4(uv*2.0-1.0,0,1);
})");
        attach(GL_FRAGMENT_SHADER,R"(#version 300 es
precision highp float;
in highp vec2 uv;
uniform sampler2D img;
uniform int aa;
out vec4 result;
float Luma(vec3 c){return dot(c,vec3(.299,.587,.114));}
vec3 Tap(vec2 p){return textureLod(img,p,0.0).rgb;}
vec3 Fxaa(vec2 uv) {
    vec2 r = 1.0/vec2(textureSize(img,0));
    vec3 m = Tap(uv);
    float nw = Luma(Tap(uv + vec2(-1, -1) * r)), ne = Luma(Tap(uv + vec2(1, -1) * r));
    float sw = Luma(Tap(uv + vec2(-1, 1) * r)), se = Luma(Tap(uv + vec2(1, 1) * r));
    float lm = Luma(m);
    float lo = min(lm, min(min(nw, ne), min(sw, se))), hi = max(lm, max(max(nw, ne), max(sw, se)));
    if (hi - lo < max(0.0312, hi * 0.125)) return m;
    vec2 dir = vec2(-((nw + ne) - (sw + se)), (nw + sw) - (ne + se));
    float reduce = max((nw + ne + sw + se) * 0.03125, 0.0078125);
    dir = clamp(dir / (min(abs(dir.x), abs(dir.y)) + reduce), -8.0, 8.0) * r;
    vec3 a = 0.5 * (Tap(uv + dir * (1.0 / 3.0 - 0.5)) + Tap(uv + dir * (2.0 / 3.0 - 0.5)));
    vec3 b = a * 0.5 + 0.25 * (Tap(uv - dir * 0.5) + Tap(uv + dir * 0.5));
    float lb = Luma(b);
    return (lb < lo || lb > hi) ? a : b;
}

void main(){
    vec3 c;
    if(aa==1) c=Fxaa(uv);
    else if(aa==2){
        vec2 d=.5/vec2(textureSize(img,0));
        c=.25*(Tap(uv+d)+Tap(uv-d)+Tap(uv+vec2(d.x,-d.y))+Tap(uv+vec2(-d.x,d.y)));
    } else c=Tap(uv);
    result=vec4(c,1);
})");
        glLinkProgram(program);
        glGetProgramiv(program,GL_LINK_STATUS,&ok);
        if (!ok) return false;
        post=program;
        program=sceneProgram;
        applied=target=color=depth=0;
        glUseProgram(program);
        aspectLoc=glGetUniformLocation(program,"aspect");
        modeLoc=glGetUniformLocation(program,"mode");
        glGenBuffers(1,&buffer);
        glBindBuffer(GL_ARRAY_BUFFER,buffer);
        using P=Scene::Point;
        glVertexAttribPointer(0,3,GL_FLOAT,GL_FALSE,sizeof(P),nullptr);
        glVertexAttribPointer(1,2,GL_FLOAT,GL_FALSE,sizeof(P),(void*)offsetof(P,u));
        glVertexAttribPointer(2,3,GL_FLOAT,GL_FALSE,sizeof(P),(void*)offsetof(P,red));
        for (int i=0;i<3;i++) glEnableVertexAttribArray(i);
        glEnable(GL_DEPTH_TEST);
        glClearColor(0,0,0,1);
        glColorMask(GL_TRUE,GL_TRUE,GL_TRUE,GL_FALSE);
        GLint samples=0;
        glGetIntegerv(GL_SAMPLES,&samples);
        EGLint w=0,h=0;
        eglQuerySurface(display,surface,EGL_WIDTH,&w);
        eglQuerySurface(display,surface,EGL_HEIGHT,&h);
        screenW=w;screenH=h;
        __android_log_print(ANDROID_LOG_INFO,"THPS3","GPU %s %dx%d MSAA=%d",glGetString(GL_RENDERER),w,h,samples);
        return glGetError()==GL_NO_ERROR;
    }
    bool begin() {
        std::lock_guard guard(lock);
        if (attached!=revision) {
            release();
            attached=revision;
            if (window && !init()) {
                __android_log_print(ANDROID_LOG_ERROR,"THPS3","EGL init failed %x, CPU fallback",eglGetError());
                release();
            }
        }
        vertices.clear();
        draws.clear();
        ++frame;
        return surface!=EGL_NO_SURFACE;
    }
    GLuint texture(const Scene& s) {
        const auto ram=mem::Base()+mem::kContiguousBase;
        const uint64_t source=uint64_t(reinterpret_cast<const uint8_t*>(s.colors)-ram);
        uint64_t key=uint64_t(s.texels-ram)<<32 | source;
        key|=uint64_t(std::countr_zero(s.tw))<<60 | uint64_t(std::countr_zero(s.th))<<28;
        auto& t=cache[key];
        if (t.frame==frame) return t.id;
        t.frame=frame;
        unsigned size=s.tw*s.th;
        const unsigned bytes=size;
        if (t.id && t.bytes.size()==bytes && !memcmp(t.bytes.data(),s.texels,bytes) &&
            !memcmp(t.palette.data(),s.colors,1024)) return t.id;
        t.bytes.assign(s.texels,s.texels+bytes);
        memcpy(t.palette.data(),s.colors,1024);
        rgba.resize(size);
        for (unsigned y=0;y<s.th;y++) for (unsigned x=0;x<s.tw;x++)
            rgba[y*s.tw+x]=s.Sample(x,y);
        if (!t.id) glGenTextures(1,&t.id);
        glBindTexture(GL_TEXTURE_2D,t.id);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,s.tw,s.th,0,GL_RGBA,GL_UNSIGNED_BYTE,rgba.data());
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        return t.id;
    }
    void batch(const Scene& s) {
        unsigned mode=s.blend && s.srcFactor==0x8003 && s.dstFactor==1 ? 2 :
                      s.blend && s.srcFactor==0x302 && s.dstFactor==0x303 ? 1 : 0;
        GLuint id=texture(s);
        if (!draws.empty()) {
            auto& d=draws.back();
            if (d.texture==id && d.mode==mode && d.address==s.address && d.alpha==(s.blendColor>>24)) return;
        }
        draws.push_back({id,s.address,mode,s.blendColor>>24,int(vertices.size()),0});
    }
    void triangle(Scene::Point a,Scene::Point b,Scene::Point c) {
        if (a.w<1 && b.w<1 && c.w<1) return;
        vertices.push_back(a);
        vertices.push_back(b);
        vertices.push_back(c);
        draws.back().count+=3;
    }
    bool present(float aspect) {
        std::lock_guard guard(lock);
        if (attached!=revision) return false;
        configure();
        glBindFramebuffer(GL_FRAMEBUFFER,target);
        glViewport(0,0,rw,rh);
        glUseProgram(program);
        glEnable(GL_DEPTH_TEST);
        glDepthMask(GL_TRUE);
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        glUniform1f(aspectLoc,aspect);
        glBufferData(GL_ARRAY_BUFFER,vertices.size()*sizeof(Scene::Point),vertices.data(),GL_STREAM_DRAW);
        auto wrap=[](unsigned m){return (m&15)==1?GL_REPEAT:(m&15)==2?GL_MIRRORED_REPEAT:GL_CLAMP_TO_EDGE;};
        const Draw* prev=nullptr;
        for (auto& d:draws) {
            if (!d.count) continue;
            glBindTexture(GL_TEXTURE_2D,d.texture);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,wrap(d.address));
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,wrap(d.address>>8));
            const auto* old=prev;
            prev=&d;
            if (!old || old->mode!=d.mode) glUniform1i(modeLoc,d.mode);
            if (!old || old->mode!=d.mode) glDepthMask(d.mode!=2);
            if (old && old->mode==d.mode && (d.mode!=2 || d.alpha==old->alpha)) {
                glDrawArrays(GL_TRIANGLES,d.first,d.count);
                continue;
            }
            glDepthFunc(d.mode==2?GL_LEQUAL:GL_LESS);
            if (!d.mode) glDisable(GL_BLEND);
            else {
                glEnable(GL_BLEND);
                if (d.mode==2) {
                    glBlendColor(0,0,0,d.alpha/255.f);
                    glBlendFunc(GL_CONSTANT_ALPHA,GL_ONE);
                } else glBlendFunc(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA);
            }
            glDrawArrays(GL_TRIANGLES,d.first,d.count);
        }
        for (auto it=cache.begin();it!=cache.end();) {
            if (frame-it->second.frame>90) {
                glDeleteTextures(1,&it->second.id);
                it=cache.erase(it);
            } else ++it;
        }
        if (target) {
            const GLenum discard=GL_DEPTH_ATTACHMENT;
            glInvalidateFramebuffer(GL_FRAMEBUFFER,1,&discard);
            glBindFramebuffer(GL_FRAMEBUFFER,0);
            glViewport(0,0,screenW,screenH);
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_BLEND);
            glUseProgram(post);
            glUniform1i(glGetUniformLocation(post,"aa"),applied>>8);
            glBindTexture(GL_TEXTURE_2D,color);
            glDrawArrays(GL_TRIANGLES,0,3);
        }
        const auto start = Clock::now();
        if (eglSwapBuffers(display,surface)) {
            const auto now = Clock::now();
            if (lastSwap != Clock::time_point{}) {
                ++sampleFrames;
                swapMs += std::chrono::duration<double,std::milli>(now-start).count();
                longestMs = std::max(longestMs, std::chrono::duration<double,std::milli>(now-lastSwap).count());
                const double elapsed = std::chrono::duration<double>(now-sampleStart).count();
                if (elapsed >= 0.5) {
                    __android_log_print(ANDROID_LOG_INFO,"THPS3","GLES %.1f fps max %.1f ms swap %.2f ms/frame",
                                        sampleFrames/elapsed, longestMs, swapMs/sampleFrames);
                    sampleFrames = 0;
                    longestMs = swapMs = 0;
                    sampleStart = now;
                }
            } else sampleStart = now;
            lastSwap = now;
            return true;
        }
        __android_log_print(ANDROID_LOG_ERROR,"THPS3","EGL swap failed %x",eglGetError());
        release();
        ++revision; // Recreate EGL on the next frame after a lost surface.
        return false;
    }
};
static Gles gpu;
}
extern "C" JNIEXPORT void JNICALL
Java_com_thxc_recomp_Thps3Activity_setSurface(JNIEnv* env,jclass,jobject surface) {
    auto& g=thps3::gpu;
    std::lock_guard guard(g.lock);
    if (g.window) ANativeWindow_release(g.window);
    g.window=surface?ANativeWindow_fromSurface(env,surface):nullptr;
    ++g.revision;
}
