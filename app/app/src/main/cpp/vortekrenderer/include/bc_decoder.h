// based on SwiftShader (https://github.com/google/swiftshader/blob/master/src/Device/BC_Decoder.cpp)

#ifndef BC_DECODER_H
#define BC_DECODER_H

#define BC_BLOCK 4u
#define BC_DECODER_MAX_TASKS 8
#define BC_ROUNDUP(x) (x + (-x & 3))
#define BC_ROUNDDOWN(x) (x & ~3)

#include "bc7_decoder.h"
#include "bc6h_decoder.h"

typedef struct BCColor {
    uint16_t c0;
    uint16_t c1;
    uint32_t idx;
} BCColor;

typedef struct BCTask {
    const uint8_t* src;
    uint8_t* dst;
    uint16_t width;   // pixels actually decoded per row (always a multiple of BC_BLOCK)
    uint16_t stride;  // dst row pitch in bytes, derived from the full destination extent
    uint16_t startY;
    uint16_t endY;
    uint8_t bcN;
    bool isAlpha;
    bool isSigned;
} BCTask;

static inline uint32_t BCDecoder_getColorIdx(const BCColor* color, int i) {
    int offset = i << 1;
    return (color->idx & (0x3 << offset)) >> offset;
}

static inline uint8_t BCDecoder_getChannelIdx(uint64_t data, int i) {
    int offset = i * 3 + 16;
    return (uint8_t)((data & (0x7ull << offset)) >> offset);
}

static inline uint8_t BCDecoder_getAlpha(uint64_t data, int i) {
    int offset = i << 2;
    int alpha = (data & (0xFull << offset)) >> offset;
    return (uint8_t)(alpha | (alpha << 4));
}

static inline void BCDecoder_extract565(uint8_t* c, uint32_t c565) {
    c[0] = ((c565 & 0x001F) << 3) | ((c565 & 0x001C) >> 2);
    c[1] = ((c565 & 0x07E0) >> 3) | ((c565 & 0x0600) >> 9);
    c[2] = ((c565 & 0xF800) >> 8) | ((c565 & 0xE000) >> 13);
}

static inline void BCDecoder_decodeAlpha(uint64_t data, uint8_t* dst, int x, int y, int width, int endY, int stride) {
    dst += 3;
    for (int j = 0, srcOffset; j < BC_BLOCK && (y + j) < endY; j++, dst += stride) {
        uint8_t* dstRow = dst;
        srcOffset = j * BC_BLOCK;
        for (int i = 0; i < BC_BLOCK && (x + i) < width; i++, dstRow += 4) {
            *dstRow = BCDecoder_getAlpha(data, srcOffset + i);
        }
    }
}

static inline void BCDecoder_decodeChannel(uint64_t data, uint8_t* dst, int x, int y, int width, int endY, int stride, int channel, bool isSigned) {
    int c[8] = {0};

    if (isSigned) {
        c[0] = (int8_t)(data & 0xFF);
        c[1] = (int8_t)((data & 0xFF00) >> 8);
    }
    else {
        c[0] = (uint8_t)(data & 0xFF);
        c[1] = (uint8_t)((data & 0xFF00) >> 8);
    }

    if (c[0] > c[1]) {
        for (int i = 2; i < 8; i++) {
            c[i] = ((8 - i) * c[0] + (i - 1) * c[1]) / 7;
        }
    }
    else {
        for (int i = 2; i < 6; i++) {
            c[i] = ((6 - i) * c[0] + (i - 1) * c[1]) / 5;
        }

        c[6] = isSigned ? -128 : 0;
        c[7] = isSigned ?  127 : 255;
    }

    for (int i, j = 0, dstOffset, srcOffset; j < BC_BLOCK && (y + j) < endY; j++) {
        dstOffset = j * stride + channel;
        srcOffset = j * BC_BLOCK;
        for (i = 0; i < BC_BLOCK && (x + i) < width; i++) {
            dst[dstOffset + (i * 4)] = (uint8_t)c[BCDecoder_getChannelIdx(data, srcOffset + i)];
        }
    }
}

static inline void BCDecoder_decodeColor(const BCColor* color, uint8_t* dst, int x, int y, int width, int endY, int stride, bool hasAlphaChannel, bool hasSeparateAlpha) {
    uint8_t c[4][4] = {0};
    c[0][3] = 255;
    c[1][3] = 255;
    c[2][3] = 255;
    c[3][3] = 255;

    BCDecoder_extract565(c[0], color->c0);
    BCDecoder_extract565(c[1], color->c1);

    if (hasSeparateAlpha || (color->c0 > color->c1)) {
        for (int i = 0; i < 4; i++) {
            c[2][i] = ((c[0][i] * 2) + c[1][i]) / 3;
            c[3][i] = ((c[1][i] * 2) + c[0][i]) / 3;
        }
    }
    else {
        for (int i = 0; i < 4; i++) c[2][i] = (c[0][i] + c[1][i]) >> 1;
        if (hasAlphaChannel) c[3][3] = 0;
    }

    for (int i, j = 0, idx, dstOffset, srcOffset; j < BC_BLOCK && (y + j) < endY; j++) {
        dstOffset = j * stride;
        srcOffset = j * BC_BLOCK;
        for (i = 0; i < BC_BLOCK && (x + i) < width; i++, dstOffset += 4) {
            idx = BCDecoder_getColorIdx(color, srcOffset + i);
            dst[dstOffset+0] = c[idx][0];
            dst[dstOffset+1] = c[idx][1];
            dst[dstOffset+2] = c[idx][2];
            dst[dstOffset+3] = c[idx][3];
        }
    }
}

static inline void BCDecoder_decodeThread(void* param) {
    BCTask* task = param;
    const int stride = task->stride;
    const int dx = 4 * BC_BLOCK;
    const int dy = stride * BC_BLOCK;

    switch (task->bcN) {
        case 1: {
            const BCColor* color = (const BCColor*)task->src;
            for (int x, y = task->startY; y < task->endY; y += BC_BLOCK, task->dst += dy) {
                uint8_t* dstRow = task->dst;
                for (x = 0; x < task->width; x += BC_BLOCK, color++, dstRow += dx) {
                    BCDecoder_decodeColor(color, dstRow, x, y, task->width, task->endY, stride, task->isAlpha, false);
                }
            }
            break;
        }
        case 2: {
            const uint64_t* alpha = (const uint64_t*)task->src;
            const BCColor* color = (const BCColor*)(task->src + 8);
            for (int x, y = task->startY; y < task->endY; y += BC_BLOCK, task->dst += dy) {
                uint8_t* dstRow = task->dst;
                for (x = 0; x < task->width; x += BC_BLOCK, alpha += 2, color += 2, dstRow += dx) {
                    BCDecoder_decodeColor(color, dstRow, x, y, task->width, task->endY, stride, task->isAlpha, true);
                    BCDecoder_decodeAlpha(*alpha, dstRow, x, y, task->width, task->endY, stride);
                }
            }
            break;
        }
        case 3: {
            const uint64_t* alpha = (const uint64_t*)task->src;
            const BCColor* color = (const BCColor*)(task->src + 8);
            for (int x, y = task->startY; y < task->endY; y += BC_BLOCK, task->dst += dy) {
                uint8_t* dstRow = task->dst;
                for (x = 0; x < task->width; x += BC_BLOCK, alpha += 2, color += 2, dstRow += dx) {
                    BCDecoder_decodeColor(color, dstRow, x, y, task->width, task->endY, stride, task->isAlpha, true);
                    BCDecoder_decodeChannel(*alpha, dstRow, x, y, task->width, task->endY, stride, 3, task->isSigned);
                }
            }
            break;
        }
        case 4: {
            const uint64_t* red = (const uint64_t*)task->src;
            for (int x, y = task->startY; y < task->endY; y += BC_BLOCK, task->dst += dy) {
                uint8_t* dstRow = task->dst;
                for (x = 0; x < task->width; x += BC_BLOCK, red++, dstRow += dx) {
                    BCDecoder_decodeChannel(*red, dstRow, x, y, task->width, task->endY, stride, 0, task->isSigned);
                }
            }
            break;
        }
        case 5: {
            const uint64_t* red = (const uint64_t*)task->src;
            const uint64_t* green = (const uint64_t*)(task->src + 8);
            for (int x, y = task->startY; y < task->endY; y += BC_BLOCK, task->dst += dy) {
                uint8_t* dstRow = task->dst;
                for (x = 0; x < task->width; x += BC_BLOCK, red += 2, green += 2, dstRow += dx) {
                    BCDecoder_decodeChannel(*red, dstRow, x, y, task->width, task->endY, stride, 0, task->isSigned);
                    BCDecoder_decodeChannel(*green, dstRow, x, y, task->width, task->endY, stride, 1, task->isSigned);
                }
            }
            break;
        }
        case 6: {
            const uint8_t* src = (const uint8_t*)task->src;
            for (int x, y = task->startY; y < task->endY; y += BC_BLOCK, task->dst += dy) {
                uint8_t* dstRow = task->dst;
                for (x = 0; x < task->width; x += BC_BLOCK, src += 16, dstRow += dx) {
                    uint8_t block[64];
                    BC6HDecoder_decodeBlock(src, block, 16, task->isSigned);

                    for (int j = 0; j < BC_BLOCK && (y + j) < task->endY; j++) {
                        for (int i = 0; i < BC_BLOCK && (x + i) < task->width; i++) {
                            uint8_t* d = dstRow + (j * stride) + (i * 4);
                            const uint8_t* s = block + (j * 16) + (i * 4);
                            d[0] = s[0];
                            d[1] = s[1];
                            d[2] = s[2];
                            d[3] = s[3];
                        }
                    }
                }
            }
            break;
        }
        case 7: {
            const uint8_t* src = (const uint8_t*)task->src;
            for (int x, y = task->startY; y < task->endY; y += BC_BLOCK, task->dst += dy) {
                uint8_t* dstRow = task->dst;
                for (x = 0; x < task->width; x += BC_BLOCK, src += 16, dstRow += dx) {
                    uint8_t block[64];
                    BC7Decoder_decodeBlock(src, block, 16);

                    for (int j = 0; j < BC_BLOCK && (y + j) < task->endY; j++) {
                        for (int i = 0; i < BC_BLOCK && (x + i) < task->width; i++) {
                            uint8_t* d = dstRow + (j * stride) + (i * 4);
                            const uint8_t* s = block + (j * 16) + (i * 4);
                            d[0] = s[0];
                            d[1] = s[1];
                            d[2] = s[2];
                            d[3] = s[3];
                        }
                    }
                }
            }
            break;
        }
    }
}

// srcSize/dstSize are the real byte counts behind src/dst. The extent coming down
// the IPC path is client controlled, so the working extent is shrunk here until
// every block the workers touch is provably inside both buffers. Without this a
// wrong extent makes BCDecoder_decodeColor()/decodeChannel() store past dst (or
// read past src) and kill the process from a worker thread.
static inline void BCDecoder_decode(const uint8_t* src, uint8_t* dst, int width, int height, int bcN, bool isNoAlphaU,
                                    size_t srcSize, size_t dstSize, ThreadPool* threadPool) {
    if (!src || !dst) return;
    if (width <= 0 || height <= 0) return;
    if (bcN < 1 || bcN > 7) return;
    // BCTask stores the extent in 16 bit fields and the loops below walk
    // stride*BC_BLOCK bytes per block row, so refuse what cannot be represented.
    if (width > 0xffff || height > 0xffff) return;

    const bool isAlpha = (bcN == 1) && !isNoAlphaU;
    // BC6H shares the BC4/BC5 convention: the "no alpha" flag carries the
    // unsigned variant (UFLOAT) while a cleared flag means signed (SFLOAT).
    const bool isSigned = ((bcN == 4 || bcN == 5 || bcN == 6)) && !isNoAlphaU;
    const int blockSize = bcN == 1 ? 8 : 16;
    const int stride = width * 4;
    const int dy = stride * BC_BLOCK;

    int blocksWide = (width + BC_BLOCK - 1) / BC_BLOCK;
    int blocksHigh = (height + BC_BLOCK - 1) / BC_BLOCK;

    // dst is addressed with the full row pitch, so the footprint only shrinks by
    // dropping block rows. src shrinks with either dimension.
    while (blocksHigh > 1) {
        uint64_t srcNeed = (uint64_t)blocksWide * blocksHigh * blockSize;
        uint64_t dstNeed = (uint64_t)blocksHigh * dy;
        if (srcNeed <= srcSize && dstNeed <= dstSize) break;
        blocksHigh--;
    }

    while (blocksWide > 1 && (uint64_t)blocksWide * blocksHigh * blockSize > srcSize) blocksWide--;

    int safeWidth = blocksWide * BC_BLOCK;
    if (safeWidth > width) safeWidth = width;

    int safeHeight = blocksHigh * BC_BLOCK;
    if (safeHeight > height) safeHeight = height;

    if (safeWidth <= 0 || safeHeight <= 0) return;

    const int skipWidth = blocksWide;

    int minTasks = safeHeight >= 256 ? BC_DECODER_MAX_TASKS : BC_DECODER_MAX_TASKS / 2;
    int numTasks = threadPool && safeHeight >= 128 ? MIN(minTasks, (int)threadPool->numThreads) : 1;
    if (numTasks < 1) numTasks = 1;

    // Every task slice must be at least one BC block row, otherwise the slice
    // boundaries drift and workers would walk off the end of dst.
    int chunkHeight = BC_ROUNDDOWN(safeHeight / numTasks);
    while (chunkHeight < BC_BLOCK && numTasks > 1) {
        numTasks--;
        chunkHeight = BC_ROUNDDOWN(safeHeight / numTasks);
    }

    BCTask* tasks = calloc(numTasks, sizeof(BCTask));
    if (!tasks) return;

    for (int i = 0; i < numTasks; i++) {
        BCTask* task = tasks + i;
        task->bcN = bcN;
        task->width = safeWidth;
        task->stride = stride;
        task->startY = i * chunkHeight;
        task->endY = i < numTasks-1 ? task->startY + chunkHeight : safeHeight;
        task->isAlpha = isAlpha;
        task->isSigned = isSigned;

        int skipHeight = task->startY / BC_BLOCK;
        task->src = src + ((size_t)skipHeight * skipWidth * blockSize);
        task->dst = dst + ((size_t)skipHeight * dy);

        if (numTasks > 1) {
            ThreadPool_run(threadPool, BCDecoder_decodeThread, task);
        }
        else BCDecoder_decodeThread(task);
    }

    if (numTasks > 1) ThreadPool_wait(threadPool);
    free(tasks);
}

#endif