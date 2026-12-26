// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
//
// libretro のコアを読み込んで動かす部品。
// ・コア（.so）を dlopen で読み込み、retro_* の関数を呼ぶ
// ・画面は OpenGL ES 3 のテクスチャに写して描く（GLSurfaceView の描画スレッドで呼ばれる）
// ・音は AAudio で鳴らす（コアから来た音をリングバッファにためて、AAudio のスレッドが取り出す）
// ・コアの関数はすべて同じスレッド（描画スレッド。読み込みだけは最初に別スレッド）から順に呼ぶ
//
// コアは読み込み直すと正しく動かないものがあるので、遊ぶ画面は別のプロセスで動かし、終わるとプロセスごと閉じる。

#include <jni.h>
#include <dlfcn.h>
#include <android/log.h>
#include <aaudio/AAudio.h>
#include <GLES3/gl3.h>
#include <EGL/egl.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <unistd.h>
#include <deque>
#include <map>
#include <string>
#include <vector>
#include "libretro_min.h"

#define TAG "JPEmuCore"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

// ---------- コアの関数 ----------

struct Core {
    void *handle = nullptr;
    void (*init)();
    void (*deinit)();
    unsigned (*api_version)();
    void (*get_system_info)(retro_system_info *);
    void (*get_system_av_info)(retro_system_av_info *);
    void (*set_environment)(retro_environment_t);
    void (*set_video_refresh)(retro_video_refresh_t);
    void (*set_audio_sample)(retro_audio_sample_t);
    void (*set_audio_sample_batch)(retro_audio_sample_batch_t);
    void (*set_input_poll)(retro_input_poll_t);
    void (*set_input_state)(retro_input_state_t);
    void (*set_controller_port_device)(unsigned, unsigned);
    void (*reset)();
    void (*run)();
    size_t (*serialize_size)();
    bool (*serialize)(void *, size_t);
    bool (*unserialize)(const void *, size_t);
    bool (*load_game)(const retro_game_info *);
    void (*unload_game)();
    void *(*get_memory_data)(unsigned);
    size_t (*get_memory_size)(unsigned);
    void (*cheat_reset)();                                    // チートの2つは、無いコアもある
    void (*cheat_set)(unsigned, bool, const char *);
};

Core core;
bool coreInited = false;
bool gameLoaded = false;
std::string corePath, systemDir, saveDir, romPath;
std::vector<uint8_t> romData;          // need_fullpath でないコアには中身を渡す。遊んでいる間は持っておく
retro_system_av_info avInfo{};
retro_pixel_format pixelFormat = RETRO_PIXEL_FORMAT_0RGB1555;

// コアの設定（SET_VARIABLES の既定値と、アプリから上書きする値）
std::map<std::string, std::string> varDefaults;
std::map<std::string, std::string> varOverrides;
bool varsChanged = false;

// 入力（ポートごとの、押しているボタンのビット）
// ビット 16〜19 は N64 の C ボタン（上・下・左・右）。コアには右のスティックとして渡す
std::atomic<uint32_t> buttons[4];
std::atomic<int32_t> analog[4][2][2];      // [ポート][左右のスティック][x, y]（-32767〜32767）

// 画面へのタッチ（DS・3DS）。画面の部品の中での位置（-1〜1、右・下がプラス）
std::atomic<float> touchX{0}, touchY{0};
std::atomic<bool> touchDown{false};
float viewScaleX = 1, viewScaleY = 1;      // 画面の部品に対する、ゲームの絵の大きさ（glDraw で決まる）
unsigned padDevice = RETRO_DEVICE_JOYPAD;  // つなぐコントローラーの種類

// ディスクの入れ替え
retro_disk_control_callback diskCtl{};
int diskCloseIn = 0;                       // あと何コマで、ふたを閉めるか

// 決まった順にボタンを押す（ディスクの面の入れ替えなど）。ゲームを1コマ進めるたびに1つ減らす
struct Press { uint32_t mask; int frames; };
std::deque<Press> presses;
uint32_t pressMask = 0;
std::string lastMessage;                   // コアが最後に出した知らせ

// ---------- 3D の描き方（OpenGL ES）を使うコア ----------
// コアは、アプリが用意した描き先（フレームバッファ）に描く。アプリはそれを画面に写す
bool hwRender = false;
retro_hw_render_callback hw{};
GLuint hwFbo = 0, hwTex = 0, hwDepth = 0;
int hwW = 0, hwH = 0;
bool hwFrame = false;                      // コアが1度でも描いたか
bool hwResize = false;                     // 描き先を大きくする必要があるか
bool hwContextLive = false;                // context_reset を呼んだあとか
void *glesLib = nullptr;

uintptr_t hwGetFramebuffer() { return hwFbo; }

retro_proc_address_t hwGetProc(const char *name) {
    auto p = (retro_proc_address_t)eglGetProcAddress(name);
    if (!p) {
        if (!glesLib) glesLib = dlopen("libGLESv3.so", RTLD_NOW | RTLD_LOCAL);
        if (glesLib) p = (retro_proc_address_t)dlsym(glesLib, name);
    }
    return p;
}

// ---------- 音（リングバッファ） ----------

constexpr uint32_t RING_FRAMES = 1 << 14;          // 約0.3秒（48kHz）
int16_t ring[RING_FRAMES * 2];
std::atomic<uint32_t> ringRead{0}, ringWrite{0};
AAudioStream *stream = nullptr;
std::atomic<bool> audioRestart{false};
bool audioWanted = true;                            // 開けなかったときに毎回開き直さないように
uint32_t targetFill = 2400;                         // ためておきたい量（フレーム数）。音の遅れと途切れにくさの釣り合い

std::atomic<float> volumeWanted{1.f};               // アプリの中の音量（音に掛ける値。1 ならコアの音のまま）
float volumeNow = 1.f;                              // いま掛けている値。音のスレッドだけが使う
constexpr float VOLUME_STEP = 1.f / 1024;           // 1フレームに変える量。0 から 1 まで約0.02秒で、「プツッ」と鳴らない

uint32_t ringFill() { return ringWrite.load(std::memory_order_acquire) - ringRead.load(std::memory_order_acquire); }

void ringPush(const int16_t *data, size_t frames) {
    uint32_t w = ringWrite.load(std::memory_order_relaxed);
    uint32_t r = ringRead.load(std::memory_order_acquire);
    uint32_t space = RING_FRAMES - (w - r);
    if (frames > space) frames = space;            // あふれる分は捨てる
    for (size_t i = 0; i < frames; i++) {
        uint32_t idx = (w + i) & (RING_FRAMES - 1);
        ring[idx * 2] = data[i * 2];
        ring[idx * 2 + 1] = data[i * 2 + 1];
    }
    ringWrite.store(w + (uint32_t)frames, std::memory_order_release);
}

aaudio_data_callback_result_t audioCallback(AAudioStream *, void *, void *audioData, int32_t numFrames) {
    auto *out = static_cast<int16_t *>(audioData);
    uint32_t r = ringRead.load(std::memory_order_relaxed);
    uint32_t w = ringWrite.load(std::memory_order_acquire);
    uint32_t avail = w - r;
    uint32_t n = (uint32_t)numFrames < avail ? (uint32_t)numFrames : avail;
    for (uint32_t i = 0; i < n; i++) {
        uint32_t idx = (r + i) & (RING_FRAMES - 1);
        out[i * 2] = ring[idx * 2];
        out[i * 2 + 1] = ring[idx * 2 + 1];
    }
    const float want = volumeWanted.load(std::memory_order_relaxed);
    if (volumeNow != 1.f || want != 1.f) {
        for (uint32_t i = 0; i < n; i++) {
            volumeNow = volumeNow < want ? std::min(volumeNow + VOLUME_STEP, want) : std::max(volumeNow - VOLUME_STEP, want);
            out[i * 2] = (int16_t)std::lround(out[i * 2] * volumeNow);
            out[i * 2 + 1] = (int16_t)std::lround(out[i * 2 + 1] * volumeNow);
        }
    }
    // 足りない分は無音
    if (n < (uint32_t)numFrames) memset(out + n * 2, 0, (numFrames - n) * 2 * sizeof(int16_t));
    ringRead.store(r + n, std::memory_order_release);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void audioError(AAudioStream *, void *, aaudio_result_t error) {
    // イヤホンを抜き差ししたときなど。止まったストリームは描画スレッドで作り直す
    LOGE("AAudio error %d", error);
    audioRestart = true;
}

void audioClose() {
    if (stream) {
        AAudioStream_requestStop(stream);
        AAudioStream_close(stream);
        stream = nullptr;
    }
}

void audioOpen() {
    audioClose();
    int rate = (int)std::lround(avInfo.timing.sample_rate);
    if (rate <= 0) return;
    AAudioStreamBuilder *b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return;
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, rate);       // 端末の速さと違えば AAudio が変換する
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setDataCallback(b, audioCallback, nullptr);
    AAudioStreamBuilder_setErrorCallback(b, audioError, nullptr);
    aaudio_result_t res = AAudioStreamBuilder_openStream(b, &stream);
    AAudioStreamBuilder_delete(b);
    if (res != AAUDIO_OK) {
        LOGE("AAudio open failed %d", res);
        stream = nullptr;
        return;
    }
    targetFill = (uint32_t)(rate * 0.05);              // 50ms 分
    volumeNow = volumeWanted.load(std::memory_order_relaxed);   // 鳴り始めだけ大きくならないように
    AAudioStream_requestStart(stream);
}

// ---------- コアからの呼び出し ----------

void coreLog(retro_log_level level, const char *fmt, ...) {
    if (level == RETRO_LOG_DEBUG) return;          // 細かい記録は多すぎて、遅くなる
    va_list ap;
    va_start(ap, fmt);
    int prio = level == RETRO_LOG_ERROR ? ANDROID_LOG_ERROR : level == RETRO_LOG_WARN ? ANDROID_LOG_WARN
             : ANDROID_LOG_INFO;
    __android_log_vprint(prio, TAG, fmt, ap);
    va_end(ap);
}

bool rumble(unsigned, int, uint16_t) { return false; }

const char *lookupVar(const char *key) {
    auto o = varOverrides.find(key);
    if (o != varOverrides.end()) return o->second.c_str();
    auto d = varDefaults.find(key);
    if (d != varDefaults.end()) return d->second.c_str();
    return nullptr;
}

bool environment(unsigned cmd, void *data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            *(bool *)data = true;
            return true;
        case RETRO_ENVIRONMENT_GET_OVERSCAN:
            *(bool *)data = false;
            return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            auto f = *(const retro_pixel_format *)data;
            if (f > RETRO_PIXEL_FORMAT_RGB565) return false;
            pixelFormat = f;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
            *(const char **)data = systemDir.c_str();
            return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
            *(const char **)data = saveDir.c_str();
            return true;
        case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
            *(const char **)data = systemDir.c_str();
            return true;
        case RETRO_ENVIRONMENT_GET_LIBRETRO_PATH:
            *(const char **)data = corePath.c_str();
            return true;
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
            ((retro_log_callback *)data)->log = coreLog;
            return true;
        case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE:
            ((retro_rumble_interface *)data)->set_rumble_state = rumble;
            return true;
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
            return true;
        case RETRO_ENVIRONMENT_GET_USERNAME:
            *(const char **)data = "JPEmu";               // DS などの、本体に登録してある名前の代わり
            return true;
        case RETRO_ENVIRONMENT_GET_LANGUAGE:
            *(unsigned *)data = RETRO_LANGUAGE_JAPANESE;
            return true;
        case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE:
            if (data) *(int *)data = 3;                    // 画面も音も使う
            return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            // 0 と答えると、コアは昔からの SET_VARIABLES で設定を伝えてくる
            *(unsigned *)data = 0;
            return true;
        case RETRO_ENVIRONMENT_SET_VARIABLES: {
            // 「説明; 値1|値2|...」の最初の値が既定値
            for (auto *v = (const retro_variable *)data; v && v->key; v++) {
                if (!v->value) continue;
                const char *semi = strchr(v->value, ';');
                if (!semi) continue;
                const char *p = semi + 1;
                while (*p == ' ') p++;
                const char *bar = strchr(p, '|');
                varDefaults[v->key] = bar ? std::string(p, bar - p) : std::string(p);
            }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            auto *v = (retro_variable *)data;
            if (!v || !v->key) return false;
            v->value = lookupVar(v->key);
            return v->value != nullptr;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
            *(bool *)data = varsChanged;
            varsChanged = false;
            return true;
        case RETRO_ENVIRONMENT_SET_GEOMETRY: {
            // 最大の大きさは、この知らせでは変わらない決まり
            unsigned mw = avInfo.geometry.max_width, mh = avInfo.geometry.max_height;
            avInfo.geometry = *(const retro_game_geometry *)data;
            avInfo.geometry.max_width = std::max(mw, avInfo.geometry.base_width);
            avInfo.geometry.max_height = std::max(mh, avInfo.geometry.base_height);
            hwResize = true;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
            double oldRate = avInfo.timing.sample_rate;
            avInfo = *(const retro_system_av_info *)data;
            if (std::fabs(oldRate - avInfo.timing.sample_rate) > 0.5) audioRestart = true;
            hwResize = true;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_DISK_CONTROL_INTERFACE_VERSION:
            *(unsigned *)data = 1;
            return true;
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE:
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE:
            if (data) diskCtl = *(const retro_disk_control_callback *)data;
            return true;
        case RETRO_ENVIRONMENT_SET_MESSAGE: {
            auto *m = (const retro_message *)data;
            if (m && m->msg) { LOGI("core message: %s", m->msg); lastMessage = m->msg; }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER:
            *(unsigned *)data = RETRO_HW_CONTEXT_OPENGLES3;
            return true;
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            // このアプリが用意できるのは OpenGL ES 3（GLSurfaceView）だけ
            auto *cb = (retro_hw_render_callback *)data;
            bool ok = cb->context_type == RETRO_HW_CONTEXT_OPENGLES2 || cb->context_type == RETRO_HW_CONTEXT_OPENGLES3 ||
                      (cb->context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION && cb->version_major <= 3);
            LOGI("SET_HW_RENDER type %u %u.%u -> %s", cb->context_type, cb->version_major, cb->version_minor, ok ? "ok" : "no");
            if (!ok) return false;
            cb->get_current_framebuffer = hwGetFramebuffer;
            cb->get_proc_address = hwGetProc;
            hw = *cb;
            hwRender = true;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_MEMORY_MAPS:
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            return true;
        case RETRO_ENVIRONMENT_SET_ROTATION:
            // このアプリは絵を回さない。できないと答えると、コアが回した絵を渡してくる（ワンダースワンの縦画面）
            return false;
        default:
            return false;
    }
}

// ---------- 画面 ----------

GLuint program = 0, texture = 0;
GLint locPos = -1, locUv = -1, locScale = -1, locBgr = -1, locTex = -1;
int texW = 0, texH = 0;
retro_pixel_format texFormat = RETRO_PIXEL_FORMAT_RGB565;
unsigned frameW = 0, frameH = 0;
std::vector<uint16_t> convBuf;                         // 0RGB1555 を RGB565 に直すときの作業用
bool glReady = false;

const char *VS = R"(#version 300 es
in vec2 aPos;
in vec2 aUv;
uniform vec2 uScale;
out vec2 vUv;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vUv = aUv * uScale;
})";

const char *FS = R"(#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
uniform int uBgr;
out vec4 outColor;
void main() {
    vec4 c = texture(uTex, vUv);
    outColor = vec4(uBgr == 1 ? c.bgr : c.rgb, 1.0);
})";

GLuint compile(GLenum type, const char *src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetShaderInfoLog(s, sizeof log, nullptr, log);
        LOGE("shader: %s", log);
    }
    return s;
}

void ensureTexture(unsigned w, unsigned h, retro_pixel_format fmt) {
    int needW = (int)std::max(w, avInfo.geometry.max_width);
    int needH = (int)std::max(h, avInfo.geometry.max_height);
    bool is32 = fmt == RETRO_PIXEL_FORMAT_XRGB8888;
    bool was32 = texFormat == RETRO_PIXEL_FORMAT_XRGB8888;
    if (texture && texW >= (int)w && texH >= (int)h && is32 == was32) return;
    if (!texture) glGenTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, texture);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    if (is32) glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, needW, needH, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    else glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB565, needW, needH, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, nullptr);
    texW = needW;
    texH = needH;
    texFormat = is32 ? RETRO_PIXEL_FORMAT_XRGB8888 : RETRO_PIXEL_FORMAT_RGB565;
}

void videoRefresh(const void *data, unsigned width, unsigned height, size_t pitch) {
    if (data == RETRO_HW_FRAME_BUFFER_VALID) {            // コアが描き先に描き終えた
        if (width && height) { frameW = width; frameH = height; hwFrame = true; }
        return;
    }
    if (!data || !glReady || width == 0 || height == 0) return;   // data が NULL は「前と同じ画面」
    ensureTexture(width, height, pixelFormat);
    glBindTexture(GL_TEXTURE_2D, texture);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    if (pixelFormat == RETRO_PIXEL_FORMAT_XRGB8888) {
        glPixelStorei(GL_UNPACK_ROW_LENGTH, (GLint)(pitch / 4));
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, data);
    } else if (pixelFormat == RETRO_PIXEL_FORMAT_RGB565) {
        glPixelStorei(GL_UNPACK_ROW_LENGTH, (GLint)(pitch / 2));
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, data);
    } else {
        convBuf.resize((size_t)width * height);
        for (unsigned y = 0; y < height; y++) {
            auto *src = (const uint16_t *)((const uint8_t *)data + y * pitch);
            uint16_t *dst = &convBuf[(size_t)y * width];
            for (unsigned x = 0; x < width; x++) {
                uint16_t p = src[x];
                dst[x] = (uint16_t)(((p & 0x7C00) << 1) | ((p & 0x03E0) << 1) | ((p & 0x0200) >> 4) | (p & 0x001F));
            }
        }
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, convBuf.data());
    }
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    frameW = width;
    frameH = height;
}

void audioSample(int16_t l, int16_t r) {
    int16_t s[2] = {l, r};
    ringPush(s, 1);
}

size_t audioBatch(const int16_t *data, size_t frames) {
    ringPush(data, frames);
    return frames;
}

void inputPoll() {}

int16_t inputState(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port >= 4) return 0;
    if ((device & 0xFF) == RETRO_DEVICE_POINTER) {
        if (port != 0 || index != 0) return 0;
        float x = touchX.load(std::memory_order_relaxed) / viewScaleX, y = touchY.load(std::memory_order_relaxed) / viewScaleY;
        bool down = touchDown.load(std::memory_order_relaxed) && std::fabs(x) <= 1 && std::fabs(y) <= 1;
        switch (id) {
            case RETRO_DEVICE_ID_POINTER_X: return (int16_t)(std::clamp(x, -1.f, 1.f) * 32767);
            case RETRO_DEVICE_ID_POINTER_Y: return (int16_t)(std::clamp(y, -1.f, 1.f) * 32767);
            case RETRO_DEVICE_ID_POINTER_PRESSED:
            case RETRO_DEVICE_ID_POINTER_COUNT: return down ? 1 : 0;
            default: return 0;
        }
    }
    if ((device & 0xFF) == RETRO_DEVICE_ANALOG) {
        // 押し込みの深さを聞かれたボタン（L2・R2 など）は、押していればいっぱいに押したことにする
        if (index == RETRO_DEVICE_INDEX_ANALOG_BUTTON) return id < 16 && (buttons[port].load(std::memory_order_relaxed) >> id & 1) ? 32767 : 0;
        if (index > 1 || id > 1) return 0;
        int32_t v = analog[port][index][id].load(std::memory_order_relaxed);
        if (index == RETRO_DEVICE_INDEX_ANALOG_RIGHT) {        // C ボタンは右のスティックを倒したことにする
            uint32_t m = buttons[port].load(std::memory_order_relaxed);
            uint32_t lo = id == 0 ? 18 : 16, hi = id == 0 ? 19 : 17;   // x: 左・右、y: 上・下
            if (m >> lo & 1) v = -32767;
            if (m >> hi & 1) v = 32767;
        }
        return (int16_t)std::clamp(v, -32767, 32767);
    }
    if ((device & 0xFF) != RETRO_DEVICE_JOYPAD) return 0;
    uint32_t m = buttons[port].load(std::memory_order_relaxed);
    if (port == 0) m |= pressMask;
    if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t)(m & 0xFFFF);
    return id < 16 ? (int16_t)((m >> id) & 1) : 0;
}

// ---------- 進める速さ ----------

bool paused = false;
double lastTime = 0, accum = 0;

double now() {
    timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec + ts.tv_nsec / 1e9;
}

template <typename T>
bool sym(T &fn, const char *name) {
    fn = reinterpret_cast<T>(dlsym(core.handle, name));
    if (!fn) LOGE("missing symbol %s", name);
    return fn != nullptr;
}

std::string jstr(JNIEnv *env, jstring s) {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c);
    env->ReleaseStringUTFChars(s, c);
    return r;
}

jbyteArray toJava(JNIEnv *env, const void *data, size_t size) {
    jbyteArray a = env->NewByteArray((jsize)size);
    env->SetByteArrayRegion(a, 0, (jsize)size, (const jbyte *)data);
    return a;
}

// 描き先（色のテクスチャと、奥行きの入れ物）を作る。描画のスレッドで呼ぶ。
// again のときは、今ある描き先の大きさだけを変える（コアが番号を覚えていてもよいように、番号は変えない）
void hwCreateTarget(bool again = false) {
    // 最大の大きさがとても大きいコア（Play! は 5120x3584）では、まず今の大きさで作り、要るときに広げる
    if ((uint64_t)avInfo.geometry.max_width * avInfo.geometry.max_height > 2048u * 2048u) {
        avInfo.geometry.max_width = avInfo.geometry.base_width;
        avInfo.geometry.max_height = avInfo.geometry.base_height;
    }
    hwW = (int)std::max(avInfo.geometry.max_width, avInfo.geometry.base_width);
    hwH = (int)std::max(avInfo.geometry.max_height, avInfo.geometry.base_height);
    if (hwW <= 0 || hwH <= 0) { hwW = 640; hwH = 480; }
    if (!again) glGenTextures(1, &hwTex);
    glBindTexture(GL_TEXTURE_2D, hwTex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, hwW, hwH, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    if (!again) glGenFramebuffers(1, &hwFbo);
    glBindFramebuffer(GL_FRAMEBUFFER, hwFbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, hwTex, 0);
    if (hw.depth) {
        if (!again) glGenRenderbuffers(1, &hwDepth);
        glBindRenderbuffer(GL_RENDERBUFFER, hwDepth);
        glRenderbufferStorage(GL_RENDERBUFFER, hw.stencil ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT24, hwW, hwH);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, hw.stencil ? GL_DEPTH_STENCIL_ATTACHMENT : GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, hwDepth);
    }
    GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (st != GL_FRAMEBUFFER_COMPLETE) LOGE("framebuffer incomplete 0x%x", st);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    LOGI("hw target %dx%d depth %d stencil %d", hwW, hwH, hw.depth, hw.stencil);
}

// コアが、今の描き先より大きな絵を描きたいと言ってきたときに、描き先を大きくする
void hwEnsureSize() {
    if (!hwResize) return;
    hwResize = false;
    if (!hwRender || !hwFbo) return;
    if ((int)avInfo.geometry.max_width <= hwW && (int)avInfo.geometry.max_height <= hwH) return;
    avInfo.geometry.max_width = std::max<unsigned>(avInfo.geometry.max_width, hwW);
    avInfo.geometry.max_height = std::max<unsigned>(avInfo.geometry.max_height, hwH);
    hwCreateTarget(true);
}

// コアが変えた GL の設定を、アプリが画面に写す前に元に戻す
void resetGlState() {
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
    glBindSampler(0, 0);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glActiveTexture(GL_TEXTURE0);
}

} // namespace

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_io_github_jpemuproject_android_play_NativeBridge_##name

JNI(jstring, loadCore)(JNIEnv *env, jclass, jstring path, jstring sysDir, jstring savDir) {
    corePath = jstr(env, path);
    systemDir = jstr(env, sysDir);
    saveDir = jstr(env, savDir);
    // Play!（PS2）は、データの置き場所を EXTERNAL_STORAGE から決める。アプリの中のセーブの場所に向ける
    setenv("EXTERNAL_STORAGE", saveDir.c_str(), 1);
    core.handle = dlopen(corePath.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!core.handle) {
        const char *e = dlerror();
        return env->NewStringUTF(e ? e : "dlopen failed");
    }
    // Play!（PS2）は Java の実行環境を使う。RetroArch と違って自分では受け取れないので、ここで渡す
    void (*setJavaVM)(JavaVM *) = nullptr;
    if (sym(setJavaVM, "_ZN9Framework7CJavaVM9SetJavaVMEP7_JavaVM")) {
        JavaVM *vm = nullptr;
        if (env->GetJavaVM(&vm) == JNI_OK) setJavaVM(vm);
    }
    bool ok = sym(core.init, "retro_init") && sym(core.deinit, "retro_deinit") &&
              sym(core.api_version, "retro_api_version") && sym(core.get_system_info, "retro_get_system_info") &&
              sym(core.get_system_av_info, "retro_get_system_av_info") && sym(core.set_environment, "retro_set_environment") &&
              sym(core.set_video_refresh, "retro_set_video_refresh") && sym(core.set_audio_sample, "retro_set_audio_sample") &&
              sym(core.set_audio_sample_batch, "retro_set_audio_sample_batch") && sym(core.set_input_poll, "retro_set_input_poll") &&
              sym(core.set_input_state, "retro_set_input_state") && sym(core.set_controller_port_device, "retro_set_controller_port_device") &&
              sym(core.reset, "retro_reset") && sym(core.run, "retro_run") && sym(core.serialize_size, "retro_serialize_size") &&
              sym(core.serialize, "retro_serialize") && sym(core.unserialize, "retro_unserialize") &&
              sym(core.load_game, "retro_load_game") && sym(core.unload_game, "retro_unload_game") &&
              sym(core.get_memory_data, "retro_get_memory_data") && sym(core.get_memory_size, "retro_get_memory_size");
    if (!ok) return env->NewStringUTF("not a libretro core");
    core.cheat_reset = reinterpret_cast<void (*)()>(dlsym(core.handle, "retro_cheat_reset"));
    core.cheat_set = reinterpret_cast<void (*)(unsigned, bool, const char *)>(dlsym(core.handle, "retro_cheat_set"));
    core.set_environment(environment);
    core.set_video_refresh(videoRefresh);
    core.set_audio_sample(audioSample);
    core.set_audio_sample_batch(audioBatch);
    core.set_input_poll(inputPoll);
    core.set_input_state(inputState);
    core.init();
    coreInited = true;
    return nullptr;
}

JNI(void, setVariable)(JNIEnv *env, jclass, jstring key, jstring value) {
    varOverrides[jstr(env, key)] = jstr(env, value);
    varsChanged = true;
}

JNI(jstring, loadGame)(JNIEnv *env, jclass, jstring path) {
    if (!coreInited) return env->NewStringUTF("core not loaded");
    romPath = jstr(env, path);
    retro_system_info si{};
    core.get_system_info(&si);
    retro_game_info gi{};
    gi.path = romPath.c_str();
    if (!si.need_fullpath) {
        FILE *f = fopen(romPath.c_str(), "rb");
        if (!f) return env->NewStringUTF("cannot open rom");
        fseek(f, 0, SEEK_END);
        long size = ftell(f);
        fseek(f, 0, SEEK_SET);
        romData.resize(size > 0 ? (size_t)size : 0);
        if (size > 0 && fread(romData.data(), 1, (size_t)size, f) != (size_t)size) {
            fclose(f);
            return env->NewStringUTF("cannot read rom");
        }
        fclose(f);
        gi.data = romData.data();
        gi.size = romData.size();
    }
    if (!core.load_game(&gi)) return env->NewStringUTF("retro_load_game failed");
    gameLoaded = true;
    core.get_system_av_info(&avInfo);
    core.set_controller_port_device(0, padDevice);
    // 大きな ROM（DS など）は、コアが自分の分を写し終えているので、こちらの分は手放す
    if (romData.size() > (48u << 20)) std::vector<uint8_t>().swap(romData);
    LOGI("loaded %s: %ux%u %.3f fps %.0f Hz", si.library_name, avInfo.geometry.base_width,
         avInfo.geometry.base_height, avInfo.timing.fps, avInfo.timing.sample_rate);
    return nullptr;
}

JNI(jstring, coreName)(JNIEnv *env, jclass) {
    if (!coreInited) return nullptr;
    retro_system_info si{};
    core.get_system_info(&si);
    std::string s = std::string(si.library_name ? si.library_name : "") + " " + (si.library_version ? si.library_version : "");
    return env->NewStringUTF(s.c_str());
}

JNI(void, glInit)(JNIEnv *, jclass) {
    // 描画の準備（画面を作り直したときも呼ばれるので、毎回作る）
    GLuint vs = compile(GL_VERTEX_SHADER, VS), fs = compile(GL_FRAGMENT_SHADER, FS);
    program = glCreateProgram();
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glLinkProgram(program);
    glDeleteShader(vs);
    glDeleteShader(fs);
    locPos = glGetAttribLocation(program, "aPos");
    locUv = glGetAttribLocation(program, "aUv");
    locScale = glGetUniformLocation(program, "uScale");
    locBgr = glGetUniformLocation(program, "uBgr");
    locTex = glGetUniformLocation(program, "uTex");
    texture = 0;
    texW = texH = 0;
    frameW = frameH = 0;
    glReady = true;
    lastTime = now();
    accum = 0;
    if (hwRender && gameLoaded) {
        // 画面を作り直したとき（GL の中身は消えている）は、コアにも作り直してもらう
        if (hwContextLive && hw.context_destroy) hw.context_destroy();
        hwCreateTarget();
        hwFrame = false;
        if (hw.context_reset) hw.context_reset();
        hwContextLive = true;
        resetGlState();
    }
}

// 戻り値は、ゲームの絵を映したか
JNI(jboolean, glDraw)(JNIEnv *, jclass, jint viewW, jint viewH) {
    if (!gameLoaded) return JNI_FALSE;
    if (audioRestart.exchange(false) || (!stream && !paused && audioWanted)) { audioOpen(); audioWanted = stream != nullptr; }

    // 時間に合わせてコアを進める。音のたまり具合で少しだけ速さを変え、音が途切れたりあふれたりしないようにする
    double t = now();
    double dt = t - lastTime;
    lastTime = t;
    if (!paused) {
        double fps = avInfo.timing.fps > 1 ? avInfo.timing.fps : 60.0;
        double frameTime = 1.0 / fps;
        if (stream) {
            double fill = (double)ringFill();
            double ratio = (fill - targetFill) / (double)targetFill;
            if (ratio > 1) ratio = 1;
            if (ratio < -1) ratio = -1;
            frameTime *= 1.0 + 0.005 * ratio;
            if (fill > targetFill * 3) accum = 0;                  // たまりすぎたら1回休む
        }
        accum += std::min(dt, 0.1);
        int runs = 0;
        while (accum >= frameTime && runs < 4) {
            pressMask = 0;
            if (!presses.empty()) {
                pressMask = presses.front().mask;
                if (--presses.front().frames <= 0) presses.pop_front();
            }
            if (diskCloseIn > 0 && --diskCloseIn == 0 && diskCtl.set_eject_state) diskCtl.set_eject_state(false);
            hwEnsureSize();
            core.run();
            accum -= frameTime;
            runs++;
        }
        if (accum > frameTime * 4) accum = 0;
    }

    if (hwRender) resetGlState();
    glViewport(0, 0, viewW, viewH);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    if (hwRender ? !hwFrame : (!texture || frameW == 0)) return JNI_FALSE;

    // 縦横の比を保って、画面の真ん中に大きく描く
    float aspect = avInfo.geometry.aspect_ratio > 0 ? avInfo.geometry.aspect_ratio : (float)frameW / (float)frameH;
    float viewAspect = (float)viewW / (float)viewH;
    float sx = 1, sy = 1;
    if (viewAspect > aspect) sx = aspect / viewAspect; else sy = viewAspect / aspect;
    viewScaleX = sx;
    viewScaleY = sy;
    const float pos[] = {-sx, -sy, sx, -sy, -sx, sy, sx, sy};
    // コアの描き先は下が原点（bottom_left_origin）なので、上下を逆に写す
    const float uvTop[] = {0, 1, 1, 1, 0, 0, 1, 0};
    const float uvBottom[] = {0, 0, 1, 0, 0, 1, 1, 1};
    const float *uv = hwRender && hw.bottom_left_origin ? uvBottom : uvTop;
    GLuint tex = hwRender ? hwTex : texture;
    int tw = hwRender ? hwW : texW, th = hwRender ? hwH : texH;

    glUseProgram(program);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex);
    glUniform1i(locTex, 0);
    glUniform2f(locScale, (float)frameW / tw, (float)frameH / th);
    glUniform1i(locBgr, !hwRender && texFormat == RETRO_PIXEL_FORMAT_XRGB8888 ? 1 : 0);
    glEnableVertexAttribArray(locPos);
    glEnableVertexAttribArray(locUv);
    glVertexAttribPointer(locPos, 2, GL_FLOAT, GL_FALSE, 0, pos);
    glVertexAttribPointer(locUv, 2, GL_FLOAT, GL_FALSE, 0, uv);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    return JNI_TRUE;
}

JNI(void, setButtons)(JNIEnv *, jclass, jint port, jint mask) {
    if (port >= 0 && port < 4) buttons[port].store((uint32_t)mask, std::memory_order_relaxed);
}

JNI(void, setAnalog)(JNIEnv *, jclass, jint port, jint stick, jint x, jint y) {
    if (port < 0 || port >= 4 || stick < 0 || stick > 1) return;
    analog[port][stick][0].store(x, std::memory_order_relaxed);
    analog[port][stick][1].store(y, std::memory_order_relaxed);
}

// x, y は画面の部品の中での位置（-1〜1、右・下がプラス）
JNI(void, setPointer)(JNIEnv *, jclass, jfloat x, jfloat y, jboolean down) {
    touchX.store(x, std::memory_order_relaxed);
    touchY.store(y, std::memory_order_relaxed);
    touchDown.store(down, std::memory_order_relaxed);
}

// 2人目からのコントローラーを、使い始めたときにつなぐ
JNI(void, plugPad)(JNIEnv *, jclass, jint port) {
    if (gameLoaded && port > 0 && port < 4) core.set_controller_port_device((unsigned)port, padDevice);
}

// loadGame の前に呼ぶ
JNI(void, setPadDevice)(JNIEnv *, jclass, jint device) { padDevice = (unsigned)device; }

// 別のディスクに入れ替える。ふたを開けて差し替え、少し進めてから閉める（ゲームが「開いた」と気づくように）
JNI(jboolean, insertDisc)(JNIEnv *env, jclass, jstring path) {
    if (!gameLoaded || !diskCtl.set_eject_state || !diskCtl.replace_image_index || !diskCtl.set_image_index) return false;
    static std::string discPath;
    discPath = jstr(env, path);
    if (!diskCtl.set_eject_state(true)) return false;
    unsigned n = diskCtl.get_num_images ? diskCtl.get_num_images() : 0;
    if (n == 0 && diskCtl.add_image_index && diskCtl.add_image_index()) n = 1;
    unsigned i = diskCtl.get_image_index ? diskCtl.get_image_index() : 0;
    if (i >= n) i = 0;
    retro_game_info gi{};
    gi.path = discPath.c_str();
    bool ok = diskCtl.replace_image_index(i, &gi) && diskCtl.set_image_index(i);
    diskCloseIn = 90;
    return ok;
}

JNI(void, setVolume)(JNIEnv *, jclass, jfloat gain) {
    volumeWanted.store(std::clamp(gain, 0.f, 1.f), std::memory_order_relaxed);
}

JNI(void, setPaused)(JNIEnv *, jclass, jboolean p) {
    paused = p;
    audioWanted = true;
    if (p) audioClose();
    else {
        lastTime = now();
        accum = 0;
        ringRead.store(ringWrite.load());
    }
}

// id は RETRO_MEMORY_SAVE_RAM（バッテリーバックアップ）か RETRO_MEMORY_RTC（カートリッジの時計）
JNI(jbyteArray, getMemory)(JNIEnv *env, jclass, jint id) {
    if (!gameLoaded) return nullptr;
    void *data = core.get_memory_data((unsigned)id);
    size_t size = core.get_memory_size((unsigned)id);
    if (!data || size == 0) return nullptr;
    return toJava(env, data, size);
}

JNI(jboolean, setMemory)(JNIEnv *env, jclass, jint id, jbyteArray bytes) {
    if (!gameLoaded || !bytes) return false;
    void *data = core.get_memory_data((unsigned)id);
    size_t size = core.get_memory_size((unsigned)id);
    if (!data || size == 0) return false;
    jsize n = env->GetArrayLength(bytes);
    // 時計の形はコアごとに違うので、大きさが合わないものは使わない（Windows 版と同じ）
    if (id == RETRO_MEMORY_RTC && (size_t)n != size) return false;
    env->GetByteArrayRegion(bytes, 0, (jsize)std::min((size_t)n, size), (jbyte *)data);
    return true;
}

// クイックセーブは 100MB を超えることがあるので、Java のメモリーを通さずにファイルでやりとりする。
// 0：コアが対応していない、1：できた、2：ファイルに書けない
JNI(jint, saveState)(JNIEnv *env, jclass, jstring path) {
    if (!gameLoaded) return 0;
    size_t size = core.serialize_size();
    if (size == 0) return 0;
    std::vector<uint8_t> buf(size);
    if (!core.serialize(buf.data(), size)) return 0;
    FILE *f = fopen(jstr(env, path).c_str(), "wb");
    if (!f) return 2;
    bool ok = fwrite(buf.data(), 1, size, f) == size && fflush(f) == 0 && fsync(fileno(f)) == 0;
    ok = fclose(f) == 0 && ok;
    return ok ? 1 : 2;
}

JNI(jboolean, loadState)(JNIEnv *env, jclass, jstring path) {
    if (!gameLoaded) return false;
    FILE *f = fopen(jstr(env, path).c_str(), "rb");
    if (!f) return false;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    rewind(f);
    std::vector<uint8_t> buf(n > 0 ? (size_t)n : 0);
    bool ok = n > 0 && fread(buf.data(), 1, buf.size(), f) == buf.size();
    fclose(f);
    return ok && core.unserialize(buf.data(), buf.size());
}

// ボタンを順に押す。前の分が終わっていなければ何もしない
JNI(jboolean, press)(JNIEnv *env, jclass, jintArray masks, jintArray frames) {
    if (!gameLoaded || !presses.empty()) return false;
    jsize n = std::min(env->GetArrayLength(masks), env->GetArrayLength(frames));
    std::vector<jint> m((size_t)n), f((size_t)n);
    env->GetIntArrayRegion(masks, 0, n, m.data());
    env->GetIntArrayRegion(frames, 0, n, f.data());
    for (jsize i = 0; i < n; i++) presses.push_back({(uint32_t)m[i], f[i]});
    lastMessage.clear();
    return true;
}

JNI(jstring, message)(JNIEnv *env, jclass) {
    return env->NewStringUTF(lastMessage.c_str());
}

// チートを全部消してから、渡されたものだけを ON にする
JNI(void, setCheats)(JNIEnv *env, jclass, jobjectArray codes) {
    if (!gameLoaded || !core.cheat_reset || !core.cheat_set) return;
    core.cheat_reset();
    jsize n = env->GetArrayLength(codes);
    for (jsize i = 0; i < n; i++) {
        auto s = (jstring)env->GetObjectArrayElement(codes, i);
        std::string code = jstr(env, s);
        core.cheat_set((unsigned)i, true, code.c_str());
        env->DeleteLocalRef(s);
    }
}

JNI(void, reset)(JNIEnv *, jclass) {
    if (gameLoaded) core.reset();
}

JNI(void, unload)(JNIEnv *, jclass) {
    audioClose();
    if (gameLoaded) core.unload_game();
    if (hwRender && hwContextLive && hw.context_destroy) hw.context_destroy();
    hwContextLive = false;
    if (coreInited) core.deinit();
    gameLoaded = coreInited = false;
    glReady = false;
    // dlclose はしない（プロセスごと閉じる）
}
