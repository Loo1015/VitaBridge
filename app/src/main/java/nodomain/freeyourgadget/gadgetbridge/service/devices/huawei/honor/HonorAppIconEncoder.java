/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.honor;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * Encodes Android application icons into Honor Band / Watch dynamic notification icon binary
 * payloads for upload via Service 0x28 ({@code fileType = 9}) in response to {@code 0xD1/0x05}.
 *
 * <p>Binary layout (verified against Honor Health {@code NotificationSyncImgUtils} +
 * {@code HnDeviceImageUtil.zipByteArr}):
 * <ol>
 *   <li>{@code int2MinLeBytes(pkgNameUtf8.length)}</li>
 *   <li>{@code pkgNameUtf8}</li>
 *   <li>{@code int2MinLeBytes(appNameUtf8.length)}</li>
 *   <li>{@code appNameUtf8}</li>
 *   <li>{@code uint16Le(width)} (2 bytes)</li>
 *   <li>{@code uint16Le(height)} (2 bytes)</li>
 *   <li>{@code colorConfig} (1 byte: {@code 0x02} for ARGB_8888)</li>
 *   <li>{@code sha256(rawRgba)} (32 raw bytes)</li>
 *   <li>RLE-compressed BGRA pixel payload</li>
 * </ol>
 */
public final class HonorAppIconEncoder {
    public static final byte COLOR_CONFIG_RGB_565 = 0x01;
    public static final byte COLOR_CONFIG_ARGB_8888 = 0x02;
    public static final byte[] SAME_PIXEL_FLAG = new byte[]{
            (byte) 0x89, (byte) 0x67, (byte) 0x45, (byte) 0x23
    };
    private static final int PIXEL_STRIDE = 4;

    private HonorAppIconEncoder() {
    }

    /**
     * Renders an Android {@link Drawable} into a {@code width x height} {@link Bitmap.Config#ARGB_8888}
     * buffer and returns its raw RGBA byte array ({@code width * height * 4} bytes).
     */
    @NonNull
    public static byte[] renderDrawableToRgba(@NonNull Drawable drawable, int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Invalid icon dimensions: " + width + "x" + height);
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
            Drawable copy = drawable.getConstantState() != null
                    ? drawable.getConstantState().newDrawable().mutate()
                    : drawable.mutate();
            copy.setBounds(0, 0, width, height);
            copy.draw(canvas);

            ByteBuffer buffer = ByteBuffer.allocate(bitmap.getByteCount());
            bitmap.copyPixelsToBuffer(buffer);
            return buffer.array();
        } finally {
            bitmap.recycle();
        }
    }

    /**
     * Pure encoder producing the complete Honor dynamic icon binary payload from raw RGBA pixels.
     */
    @NonNull
    public static byte[] encode(
            @NonNull String packageName,
            @Nullable String appName,
            int width,
            int height,
            @NonNull byte[] rawRgba
    ) {
        if (packageName.isEmpty()) {
            throw new IllegalArgumentException("packageName must not be empty");
        }
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Invalid icon dimensions: " + width + "x" + height);
        }
        final int expectedLen = width * height * PIXEL_STRIDE;
        if (rawRgba.length != expectedLen) {
            throw new IllegalArgumentException(
                    "Expected " + expectedLen + " RGBA bytes, got " + rawRgba.length
            );
        }

        final byte[] pkgNameBytes = packageName.getBytes(StandardCharsets.UTF_8);
        final byte[] appNameBytes = (appName != null ? appName : "").getBytes(StandardCharsets.UTF_8);
        final byte[] pkgLenBytes = int2MinLeBytes(pkgNameBytes.length);
        final byte[] appLenBytes = int2MinLeBytes(appNameBytes.length);
        final byte[] widthBytes = uint16Le(width);
        final byte[] heightBytes = uint16Le(height);
        final byte[] colorConfigBytes = new byte[]{COLOR_CONFIG_ARGB_8888};
        final byte[] checkCodeBytes = sha256(rawRgba);
        final byte[] compressedPixels = compressBgraRle(rawRgba);

        final int totalSize = pkgLenBytes.length
                + pkgNameBytes.length
                + appLenBytes.length
                + appNameBytes.length
                + widthBytes.length
                + heightBytes.length
                + colorConfigBytes.length
                + checkCodeBytes.length
                + compressedPixels.length;

        ByteArrayOutputStream out = new ByteArrayOutputStream(totalSize);
        out.write(pkgLenBytes, 0, pkgLenBytes.length);
        out.write(pkgNameBytes, 0, pkgNameBytes.length);
        out.write(appLenBytes, 0, appLenBytes.length);
        out.write(appNameBytes, 0, appNameBytes.length);
        out.write(widthBytes, 0, widthBytes.length);
        out.write(heightBytes, 0, heightBytes.length);
        out.write(colorConfigBytes, 0, colorConfigBytes.length);
        out.write(checkCodeBytes, 0, checkCodeBytes.length);
        out.write(compressedPixels, 0, compressedPixels.length);
        return out.toByteArray();
    }

    /**
     * Compresses raw RGBA pixel bytes into BGRA with Honor's RLE format:
     * runs of {@code > 2} identical 4-byte pixels are encoded as
     * {@code SAME_PIXEL_FLAG (4B) + BGRA (4B) + uint32Le(runCount) (4B)};
     * shorter runs emit literal BGRA pixels (4B each).
     */
    @NonNull
    public static byte[] compressBgraRle(@NonNull byte[] rawRgba) {
        if ((rawRgba.length % PIXEL_STRIDE) != 0) {
            throw new IllegalArgumentException("rawRgba length must be a multiple of 4");
        }
        final int len = rawRgba.length;
        final byte[] out = new byte[len];
        int i = 0;
        int j = 0;

        while (i + PIXEL_STRIDE <= len) {
            int run = countEqualPixels(rawRgba, i, len);
            if (run > 2) {
                System.arraycopy(SAME_PIXEL_FLAG, 0, out, j, PIXEL_STRIDE);
                out[j + 4] = rawRgba[i + 2]; // B
                out[j + 5] = rawRgba[i + 1]; // G
                out[j + 6] = rawRgba[i];     // R
                out[j + 7] = rawRgba[i + 3]; // A
                out[j + 8] = (byte) (run & 0xFF);
                out[j + 9] = (byte) ((run >>> 8) & 0xFF);
                out[j + 10] = (byte) ((run >>> 16) & 0xFF);
                out[j + 11] = (byte) ((run >>> 24) & 0xFF);
                i += run * PIXEL_STRIDE;
                j += 12;
            } else {
                out[j] = rawRgba[i + 2];     // B
                out[j + 1] = rawRgba[i + 1]; // G
                out[j + 2] = rawRgba[i];     // R
                out[j + 3] = rawRgba[i + 3]; // A
                i += PIXEL_STRIDE;
                j += PIXEL_STRIDE;
            }
        }

        final int finalLen = Math.min(len, j);
        return Arrays.copyOf(out, finalLen);
    }

    private static int countEqualPixels(byte[] data, int offset, int len) {
        final byte b0 = data[offset];
        final byte b1 = data[offset + 1];
        final byte b2 = data[offset + 2];
        final byte b3 = data[offset + 3];
        int count = 1;
        int pos = offset + PIXEL_STRIDE;
        while (pos + PIXEL_STRIDE <= len
                && data[pos] == b0
                && data[pos + 1] == b1
                && data[pos + 2] == b2
                && data[pos + 3] == b3) {
            count++;
            pos += PIXEL_STRIDE;
        }
        return count;
    }

    /**
     * Encodes a non-negative integer into minimal little-endian bytes (1 byte for {@code 0..255}).
     */
    @NonNull
    public static byte[] int2MinLeBytes(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("Negative length: " + value);
        }
        if (value == 0) {
            return new byte[]{0};
        }
        byte[] tmp = new byte[4];
        int n = 0;
        int v = value;
        while (v != 0) {
            tmp[n++] = (byte) (v & 0xFF);
            v >>>= 8;
        }
        return Arrays.copyOf(tmp, n);
    }

    /**
     * Encodes an integer into 2 little-endian bytes ({@code uint16Le}).
     */
    @NonNull
    public static byte[] uint16Le(int value) {
        return new byte[]{
                (byte) (value & 0xFF),
                (byte) ((value >>> 8) & 0xFF)
        };
    }

    @NonNull
    public static byte[] sha256(@NonNull byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
