// Small C ABI around libvpx. Input is top-down packed BGRX from a Windows DIB.
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <vpx/vp8cx.h>
#include <vpx/vpx_encoder.h>

#ifdef _WIN32
#define API __declspec(dllexport)
#else
#define API __attribute__((visibility("default")))
#endif

typedef struct {
    vpx_codec_ctx_t codec;
    vpx_image_t *image;
    uint8_t *previous;
    int64_t frame;
} Stream;

API void lex_free(Stream *s) {
    if (!s) return;
    if (s->codec.iface) vpx_codec_destroy(&s->codec);
    if (s->image) vpx_img_free(s->image);
    free(s->previous);
    free(s);
}

API Stream *lex_create(int w, int h, int fps, int kbps) {
    if (w < 2 || h < 2 || w > 1280 || h > 1280 || (w | h) & 1 ||
        fps < 1 || fps > 60 || kbps < 100 || kbps > 8000) return NULL;
    vpx_codec_enc_cfg_t cfg;
    vpx_codec_iface_t *vp8 = vpx_codec_vp8_cx();
    if (vpx_codec_enc_config_default(vp8, &cfg, 0)) return NULL;
    cfg.g_w = w;
    cfg.g_h = h;
    cfg.g_timebase.num = 1;
    cfg.g_timebase.den = fps;
    cfg.g_threads = 3;
    cfg.g_lag_in_frames = 0;
    cfg.rc_end_usage = VPX_CBR;
    cfg.rc_target_bitrate = kbps;
    cfg.rc_dropframe_thresh = 0;
    cfg.rc_buf_sz = 600;
    cfg.rc_buf_initial_sz = 300;
    cfg.rc_buf_optimal_sz = 400;
    cfg.kf_max_dist = fps * 3;
    Stream *s = calloc(1, sizeof(*s));
    if (!s) return NULL;
    s->image = vpx_img_alloc(NULL, VPX_IMG_FMT_I420, w, h, 32);
    s->previous = malloc(w * h * 4);
    if (!s->image || !s->previous || vpx_codec_enc_init(&s->codec, vp8, &cfg, 0) ||
        vpx_codec_control(&s->codec, VP8E_SET_CPUUSED, -10)) {
        lex_free(s);
        return NULL;
    }
    return s;
}

// BT.601 video range. One chroma pair per 2 x 2 block, averaged before conversion.
static void to_i420(vpx_image_t *im, const uint8_t *src) {
    int w = im->d_w;
    for (int y = 0; y < (int)im->d_h; y += 2) {
        uint8_t *luma = im->planes[0] + y * im->stride[0];
        uint8_t *u = im->planes[1] + (y / 2) * im->stride[1];
        uint8_t *v = im->planes[2] + (y / 2) * im->stride[2];
        for (int x = 0; x < w; x += 2) {
            int b = 0, g = 0, r = 0;
            for (int j = 0; j < 2; j++) {
                const uint8_t *p = src + ((y+j)*w + x)*4;
                for (int i = 0; i < 2; i++, p += 4) {
                    b += p[0]; g += p[1]; r += p[2];
                    luma[j*im->stride[0]+x+i] = 16 + ((66*p[2] + 129*p[1] + 25*p[0] + 128) >> 8);
                }
            }
            u[x/2] = 128 + ((-38*r - 74*g + 112*b + 512) >> 10);
            v[x/2] = 128 + ((112*r - 94*g - 18*b + 512) >> 10);
        }
    }
}

// Returns 0 for unchanged pixels. No output packet may be skipped once encoded.
API int lex_encode(Stream *s, const uint8_t *src, int length, uint8_t *dst, int capacity) {
    if (!s || !src || !dst || capacity < 1 || (unsigned)length != s->image->d_w*s->image->d_h*4) return -1;
    if (s->frame && !memcmp(src, s->previous, length)) return 0;
    memcpy(s->previous, src, length);
    to_i420(s->image, src);
    if (vpx_codec_encode(&s->codec, s->image, s->frame++, 1, 0, VPX_DL_REALTIME)) return -1;
    vpx_codec_iter_t iter = NULL;
    const vpx_codec_cx_pkt_t *packet;
    while ((packet = vpx_codec_get_cx_data(&s->codec, &iter))) {
        if (packet->kind != VPX_CODEC_CX_FRAME_PKT) continue;
        if (packet->data.frame.sz > (size_t)capacity) return -1;
        memcpy(dst, packet->data.frame.buf, packet->data.frame.sz);
        return (int)packet->data.frame.sz;
    }
    return -1;
}
