import { test } from 'node:test';
import assert from 'node:assert/strict';
import { register } from 'node:module';

// See zxing-cjs-hook.mjs: Node cannot see the named exports of @zxing/library's
// CommonJS build, so the hook goes in before the first import of the package.
register('./zxing-cjs-hook.mjs', import.meta.url);
const { BarcodeFormat, BitMatrix, ChecksumException, FormatException, NotFoundException, QRCodeWriter } = await import('@zxing/library');
const { createTicketQrReader } = await import('../../../resources/js/ticket-qr-reader.js');

const code = 'uM3AHOr4O9FK8OWt26lS4rCMvQGEB4ZUbMF07r6xjNbjhZLROJZvsCQNiM7Zvcbh';

for (const rotated of [false, true]) {
    test(`decodes a genuine ticket QR${rotated ? ' upside down' : ''}`, () => {
        const matrix = new QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 480, 480, new Map());
        if (rotated) matrix.rotate180();
        const result = createTicketQrReader().decodeBitmap({ getBlackMatrix: () => matrix });
        assert.equal(result.getText(), code);
    });
}

test('rejects an empty frame and a QR whose data modules have been erased', () => {
    const damaged = new QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 480, 480, new Map());
    for (let y = 150; y < 400; y++) {
        for (let x = 100; x < 400; x++) damaged.unset(x, y);
    }
    const reader = createTicketQrReader();
    for (const matrix of [new BitMatrix(480, 480), damaged]) {
        assert.throws(() => reader.decodeBitmap({ getBlackMatrix: () => matrix }));
    }
});

// The camera path: BrowserCodeReader draws each video frame on a canvas and
// calls decodeFromCanvas, which reads the RGBA pixels, binarizes them and
// looks for the QR. This fake canvas hands over a synthetic phone frame
// (tilted, off centre, uneven light, sensor noise) so the whole pipeline
// runs in Node without a camera.
function cameraFrame({ text = code, angle = 0, scale = 4, offsetX = 0, offsetY = 0, width = 640, height = 480 } = {}) {
    const matrix = text ? new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, new Map()) : null;
    const size = matrix?.getWidth() ?? 0;
    const cos = Math.cos(angle * Math.PI / 180);
    const sin = Math.sin(angle * Math.PI / 180);
    const cx = width / 2 + offsetX;
    const cy = height / 2 + offsetY;
    // mulberry32: the same "sensor noise" on every run.
    let seed = 20261204;
    const noise = () => {
        seed = (seed + 0x6D2B79F5) | 0;
        let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
        t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
        return (((t ^ (t >>> 14)) >>> 0) / 4294967296 - 0.5) * 20;
    };
    const data = new Uint8ClampedArray(width * height * 4);
    for (let y = 0; y < height; y++) {
        for (let x = 0; x < width; x++) {
            // 2x2 supersampling softens the module edges like a real lens.
            let dark = 0;
            for (const [dx, dy] of [[0.25, 0.25], [0.75, 0.25], [0.25, 0.75], [0.75, 0.75]]) {
                const px = x + dx - cx;
                const py = y + dy - cy;
                const u = Math.floor((px * cos + py * sin) / scale + size / 2);
                const v = Math.floor((-px * sin + py * cos) / scale + size / 2);
                if (matrix && u >= 0 && v >= 0 && u < size && v < size && matrix.get(u, v)) dark++;
            }
            const light = 150 + 70 * (x / width) - 30 * (y / height);
            const value = light - dark * (light - 55) / 4 + noise();
            const i = (y * width + x) * 4;
            data[i] = data[i + 1] = data[i + 2] = value;
            data[i + 3] = 255;
        }
    }
    const context = { getImageData: () => ({ data, width, height }) };
    return { width, height, getContext: () => context };
}

test('reads a ticket from a tilted, noisy camera frame like the scan loop does', () => {
    const reader = createTicketQrReader();
    for (const frame of [cameraFrame(), cameraFrame({ angle: 9, scale: 3.5, offsetX: -120, offsetY: 40 }), cameraFrame({ angle: 180 + 4, scale: 5, offsetY: -30 })]) {
        assert.equal(reader.decodeFromCanvas(frame).getText(), code);
    }
});

test('reports a frame without a QR, or with the QR cut off, as not found so the scan loop keeps going', () => {
    const reader = createTicketQrReader();
    for (const frame of [cameraFrame({ text: null }), cameraFrame({ offsetX: 300 })]) {
        assert.throws(() => reader.decodeFromCanvas(frame), (error) => error instanceof NotFoundException || error instanceof ChecksumException || error instanceof FormatException);
    }
});
