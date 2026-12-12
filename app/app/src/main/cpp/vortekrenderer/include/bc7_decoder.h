#ifndef VORTEK_BC7_DECODER_H
#define VORTEK_BC7_DECODER_H

// BC7 decompression uses bcdec by Sergii "iOrange" Kudlai (public domain /
// MIT, see the license at the end of bcdec.h):
// https://github.com/iOrange/bcdec
#define BCDEC_STATIC
#define BCDEC_IMPLEMENTATION
#include "bcdec.h"

// bcdec produces RGBA8; Vortek's DECOMPRESSED_FORMAT is BGRA8, matching the
// channel order written by BCDecoder_decodeColor() for the BC1-5 path.
static inline void BC7Decoder_decodeBlock(const void* src, uint8_t* dst, int dstPitch) {
    uint8_t rgba[64];
    bcdec_bc7(src, rgba, 16);

    for (int y = 0; y < 4; y++) {
        const uint8_t* srcRow = rgba + y * 16;
        uint8_t* dstRow = dst + y * dstPitch;

        for (int x = 0; x < 4; x++) {
            const uint8_t* s = srcRow + x * 4;
            uint8_t* d = dstRow + x * 4;
            d[0] = s[2];
            d[1] = s[1];
            d[2] = s[0];
            d[3] = s[3];
        }
    }
}

#endif
