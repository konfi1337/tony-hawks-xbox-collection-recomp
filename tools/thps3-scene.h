#pragma once
#include <algorithm>
#include <array>
#include <bit>
#include <cmath>
#include <cstdint>
#include <vector>
#include "xdk/nv2a_constants.h"
#include "kernel/kernel.h"
#include "kernel/memory.h"

namespace thps3 {
// Software preview of fixed-function NV2A indexed draws. The composite
// matrix already includes the Xbox viewport. Preserve vertical FOV.
struct Scene {
    static constexpr int width = 864, height = 432;
    float aspect = 16.f/9;
    std::vector<uint32_t> color = std::vector<uint32_t>(width*height, 0xff000000);
    std::vector<float> depth = std::vector<float>(width*height);
    unsigned triangles = 0;
    uint32_t offsets[16]{}, layouts[16]{}, kind = 0;
    float matrix[16]{};
    bool blend=false;
    uint32_t srcFactor=1, dstFactor=0, blendColor=0;
    bool skinned = false, mainSurface = true;
    d3d::VertexConstantUpload upload;
    std::array<std::array<float, 4>, 192> constants{};
    struct Point { float x, y, w, u, v; float red=128, green=128, blue=128; };
#ifdef __ANDROID__
    bool accelerated=false;
    void BeginBatch();
    void Submit(Point p, Point q, Point r);
#endif
    Point a{}, b{};
    unsigned count = 0;
    const uint8_t* texels = nullptr;
    const uint32_t* colors = nullptr;
    uint32_t address = 0x10101, border = 0;
    unsigned tw = 0, th = 0, common = 0;

    void Clear() {
        triangles = 0;
#ifdef __ANDROID__
        if (accelerated) return;
#endif
        std::fill(color.begin(), color.end(), 0xff000000);
        std::fill(depth.begin(), depth.end(), 0.f);
    }

    // Morton order until the shorter texture axis runs out of bits.
    static unsigned Spread(unsigned n) {
        n = (n | n << 8) & 0x00ff00ff;
        n = (n | n << 4) & 0x0f0f0f0f;
        n = (n | n << 2) & 0x33333333;
        return (n | n << 1) & 0x55555555;
    }
    static unsigned Coordinate(int i, unsigned extent, unsigned mode) {
        const unsigned mask=extent-1;
        switch (mode & 15) {
            case 2: return (unsigned(i)&extent ? ~unsigned(i) : unsigned(i)) & mask;
            case 3: case 5: return unsigned(std::clamp(i,0,int(mask)));
            case 4: return unsigned(i); // out-of-range selects the border color
            default: return unsigned(i)&mask;
        }
    }
    uint32_t Sample(float u, float v) const {
        if (!(std::abs(u) < 1e9f && std::abs(v) < 1e9f)) return 0;
        unsigned x = Coordinate(int(std::floor(u)),tw,address);
        unsigned y = Coordinate(int(std::floor(v)),th,address>>8);
        if (x>=tw || y>=th) return border;
        unsigned outer = ((x|y) & ~(common-1))*common;
        const unsigned index=outer | Spread(x & (common-1)) | (Spread(y & (common-1)) << 1);
        return colors[texels[index]];
    }
    Point Vertex(uint32_t i) const {
        const uint32_t pos = offsets[0] + i*((layouts[0] >> 8) & 255);
        const int tex = skinned ? 5 : 9;
        const uint32_t uv = offsets[tex] + i*((layouts[tex] >> 8) & 255);
        if (pos > mem::kPhysicalSize-12 || uv > mem::kPhysicalSize-8) return {};
        auto read = [](uint32_t p) { return std::bit_cast<float>(kernel::R32(mem::kContiguousBase+p)); };
        float x = read(pos), y = read(pos+4), z = read(pos+8);
        // XDK 4039 skinned mesh program. v2 holds signed row offsets
        // into the bone palette at c74. c60..63 project the blended point.
        if (skinned) {
            const uint32_t weights = offsets[1]+i*56, joints = offsets[2]+i*56;
            if (weights>mem::kPhysicalSize-16 || joints>mem::kPhysicalSize-8) return {};
            float xyz[3]{};
            for (int j=0; j<3; ++j) {
                const float weight = read(weights+j*4);
                if (weight==0.f) continue;
                unsigned row = kernel::R16(mem::kContiguousBase+joints+j*2);
                if (row>113) return {};
                for (int k=0;k<3;++k) {
                    const auto& m=constants[74+row+k];
                    xyz[k]+=weight*(m[0]*x+m[1]*y+m[2]*z+m[3]);
                }
            }
            auto project=[&](int k) {
                const auto& m=constants[k];
                return m[0]*xyz[0]+m[1]*xyz[1]+m[2]*xyz[2]+m[3];
            };
            const float w=project(63);
            return {320*(w+project(60)),240*(w-project(61)),w,read(uv)*tw,read(uv+4)*th};
        }
        auto dot = [&](int k) { return matrix[k]*x+matrix[k+1]*y+matrix[k+2]*z+matrix[k+3]; };
        Point point{dot(0), dot(4), dot(12), read(uv)*tw, read(uv+4)*th};
        // Fixed meshes carry baked diffuse lighting in v3 (D3DCOLOR).
        if ((layouts[3]&255)==0x40) {
            const uint32_t addr=offsets[3]+i*((layouts[3]>>8)&255);
            if (addr>mem::kPhysicalSize-4) return {};
            const auto argb=kernel::R32(mem::kContiguousBase+addr);
            point.red=(argb>>16)&255;
            point.green=(argb>>8)&255;
            point.blue=argb&255;
        }
        return point;
    }
    void Raster(Point p, Point q, Point r) {
        auto project = [&](Point& v) {
            v.w = 1.f/v.w;
            v.x = width*.5f + (v.x*v.w-320.f)*(width/(480.f*aspect));
            v.y *= v.w*(height/480.f);
            v.u *= v.w;
            v.v *= v.w;
            return std::abs(v.x)<1e7f && std::abs(v.y)<1e7f;
        };
        if (!project(p) || !project(q) || !project(r)) return;
        const int x0 = std::max(0,int(std::ceil(std::min({p.x,q.x,r.x}))));
        const int y0 = std::max(0,int(std::ceil(std::min({p.y,q.y,r.y}))));
        const int x1 = std::min(width-1,int(std::max({p.x,q.x,r.x})));
        const int y1 = std::min(height-1,int(std::max({p.y,q.y,r.y})));
        if (x1<x0 || y1<y0) return;
        const float dx=q.x-p.x, dy=q.y-p.y, ex=r.x-p.x, ey=r.y-p.y;
        const float area=dx*ey-dy*ex;
        if (std::abs(area)<0.001f) return;
        const float sx=ey/area, sy=-ex/area, tx=-dy/area, ty=dx/area;
        ++triangles;
        for (int y=y0; y<=y1; ++y) {
            float s=(x0-p.x)*sx+(y-p.y)*sy, t=(x0-p.x)*tx+(y-p.y)*ty;
            for (int x=x0; x<=x1; ++x, s+=sx, t+=tx) {
                const float f=1-s-t;
                if (f<0 || s<0 || t<0) continue;
                const int idx=y*width+x;
                const float w=p.w*f+q.w*s+r.w*t;
                const bool additive=blend && srcFactor==0x8003 && dstFactor==1;
                if (w<depth[idx] || (w==depth[idx] && !additive)) continue;
                const float d=1.f/w;
                auto c=Sample((p.u*f+q.u*s+r.u*t)*d,(p.v*f+q.v*s+r.v*t)*d);
                const bool translucent=blend && srcFactor==0x302 && dstFactor==0x303;
                if (!additive && (c>>24)<(translucent?1u:96u)) continue;
                // Approximate the fixed-function double modulation with 128 as neutral.
                auto shade=[&](unsigned channel,float a,float b,float e) {
                    const float light=std::clamp(a*f+b*s+e*t,0.f,255.f);
                    return std::min(255u,unsigned((channel&255)*light*(1.f/128.f)));
                };
                auto shaded=0xff000000 | (shade(c>>16,p.red,q.red,r.red)<<16)
                           | (shade(c>>8,p.green,q.green,r.green)<<8)
                           | shade(c,p.blue,q.blue,r.blue);
                if (additive || translucent) {
                    const unsigned alpha=(additive ? blendColor : c)>>24;
                    const unsigned dst=additive ? 255 : 255-alpha;
                    auto mix=[&](unsigned shift) {
                        unsigned v=((shaded>>shift)&255)*alpha+((color[idx]>>shift)&255)*dst;
                        return std::min(255u,(v+127)/255)<<shift;
                    };
                    shaded=0xff000000|mix(16)|mix(8)|mix(0);
                }
                color[idx]=shaded;
                if (!additive) depth[idx]=w;
            }
        }
    }
    void Triangle(Point p, Point q, Point r) {
#ifdef __ANDROID__
        if (accelerated) { Submit(p,q,r); ++triangles; return; }
#endif
        // Clip in homogeneous space before the perspective divide.
        constexpr float nearPlane=1.f;
        if (p.w>=nearPlane && q.w>=nearPlane && r.w>=nearPlane) return Raster(p,q,r);
        if (p.w<nearPlane && q.w<nearPlane && r.w<nearPlane) return;
        Point poly[4];
        int n=0;
        auto edge=[&](Point l, Point h) {
            if (l.w>=nearPlane) poly[n++]=l;
            if ((l.w>=nearPlane)==(h.w>=nearPlane)) return;
            float t=(nearPlane-l.w)/(h.w-l.w);
            poly[n++]={l.x+t*(h.x-l.x),l.y+t*(h.y-l.y),nearPlane,
                       l.u+t*(h.u-l.u),l.v+t*(h.v-l.v),
                       l.red+t*(h.red-l.red), l.green+t*(h.green-l.green),
                       l.blue+t*(h.blue-l.blue)};
        };
        edge(p,q); edge(q,r); edge(r,p);
        for (int i=2;i<n;++i) Raster(poly[0],poly[i-1],poly[i]);
    }
    void Index(uint32_t index) {
        auto c=Vertex(index);
        if (count>=2) Triangle(a,b,c);
        a=b; b=c;
        ++count;
        if (kind==5 && count==3) count=0;
    }
    void Command(unsigned method, uint32_t data, unsigned words, uint32_t texture,
                 uint32_t format, uint32_t palette, uint32_t control) {
        using kernel::R32;
        if (method==0x1b08) address=R32(data);
        else if (method==0x1b24) border=R32(data);
        else if (method==0x304) blend=R32(data)!=0;
        else if (method==0x344) srcFactor=R32(data);
        else if (method==0x348) dstFactor=R32(data);
        else if (method==0x34c) blendColor=R32(data);
        else if (method==0x200 && words>=2) {
            // Exclude the smaller offscreen skater shadow maps.
            mainSurface=(R32(data)>>16)==640 && (R32(data+4)>>16)==480;
        } else if (method==0x1ea4 || method==0xb80) {
            for (unsigned i=0;i<words;++i) upload.Apply(method+4*i,R32(data+4*i),constants);
        } else if (method==0x680 && words==16) {
            for (int i=0;i<16;++i) matrix[i]=std::bit_cast<float>(R32(data+i*4));
        } else if (method>=0x1720 && method<0x17a0) {
            auto slot=(method-0x1720)/4;
            for (unsigned i=0; i<words && slot+i<32; ++i) {
                if (slot+i<16) offsets[slot+i]=R32(data+4*i)&0x03ffffff;
                else layouts[slot+i-16]=R32(data+4*i);
            }
        } else if (method==0x17fc) {
            kind=0;
            count=0;
            const auto prim=R32(data);
            skinned=layouts[0]==0x3832 && layouts[1]==0x3842 && layouts[2]==0x3845 && layouts[5]==0x3822;
            if (!mainSurface || (prim!=5 && prim!=6) || (layouts[0]&255)!=0x32 || (!skinned && (layouts[9]&255)!=0x22) ||
                !(control&0x40000000) || ((format>>8)&255)!=11 ||
                !palette || palette>mem::kPhysicalSize-1024) return;
            tw=1u<<((format>>20)&15);
            th=1u<<((format>>24)&15);
            common=std::min(tw,th);
            if (tw>1024 || th>1024 || texture>mem::kPhysicalSize-tw*th) return;
            const auto ram=mem::Base()+mem::kContiguousBase;
            colors=reinterpret_cast<const uint32_t*>(ram+palette);
            texels=ram+texture;
            kind=prim;
#ifdef __ANDROID__
            if (accelerated) BeginBatch();
#endif
        } else if (kind && (method==0x1800 || method==0x1808)) {
            for (unsigned i=0;i<words;++i) {
                uint32_t word=R32(data+4*i);
                Index(word&65535);
                if (method==0x1800) Index(word>>16);
            }
        }
    }
};
}
