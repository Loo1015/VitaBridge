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

import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class HonorAppIconEncoderTest {

    @Test
    public void int2MinLeBytes_matchesHonorHealthEncoding() {
        Assert.assertArrayEquals(new byte[]{0x00}, HonorAppIconEncoder.int2MinLeBytes(0));
        Assert.assertArrayEquals(new byte[]{0x19}, HonorAppIconEncoder.int2MinLeBytes(25));
        Assert.assertArrayEquals(new byte[]{(byte) 0xFF}, HonorAppIconEncoder.int2MinLeBytes(255));
        Assert.assertArrayEquals(new byte[]{0x00, 0x01}, HonorAppIconEncoder.int2MinLeBytes(256));
        Assert.assertArrayEquals(new byte[]{0x56, 0x34, 0x12}, HonorAppIconEncoder.int2MinLeBytes(0x123456));
    }

    @Test
    public void compressBgraRle_swapsRgbaToBgraAndCompressesRunsGreaterThanTwo() {
        // Pixel A: RGBA (0x11, 0x22, 0x33, 0xFF) -> BGRA (0x33, 0x22, 0x11, 0xFF)
        // Pixel B: RGBA (0xAA, 0xBB, 0xCC, 0x80) -> BGRA (0xCC, 0xBB, 0xAA, 0x80)
        // Sequence: A, A (run=2 -> literal), B, B, B, B (run=4 -> RLE)
        byte[] raw = new byte[]{
                0x11, 0x22, 0x33, (byte) 0xFF,
                0x11, 0x22, 0x33, (byte) 0xFF,
                (byte) 0xAA, (byte) 0xBB, (byte) 0xCC, (byte) 0x80,
                (byte) 0xAA, (byte) 0xBB, (byte) 0xCC, (byte) 0x80,
                (byte) 0xAA, (byte) 0xBB, (byte) 0xCC, (byte) 0x80,
                (byte) 0xAA, (byte) 0xBB, (byte) 0xCC, (byte) 0x80,
        };

        byte[] compressed = HonorAppIconEncoder.compressBgraRle(raw);
        byte[] expected = new byte[]{
                // Two literal BGRA pixels for run=2
                0x33, 0x22, 0x11, (byte) 0xFF,
                0x33, 0x22, 0x11, (byte) 0xFF,
                // RLE header (SAME_PIXEL_FLAG)
                (byte) 0x89, 0x67, 0x45, 0x23,
                // Pixel B in BGRA
                (byte) 0xCC, (byte) 0xBB, (byte) 0xAA, (byte) 0x80,
                // Run length = 4 in uint32 LE
                0x04, 0x00, 0x00, 0x00,
        };
        Assert.assertArrayEquals(expected, compressed);
    }

    @Test
    public void encode_buildsExactHonorHeaderAndCompressedPayload() {
        String pkg = "com.tencent.androidqqmail";
        String appName = "QQ邮箱";
        int width = 32;
        int height = 32;
        byte[] rawRgba = new byte[width * height * 4];
        // Fill all 1024 pixels with RGBA (0x10, 0x20, 0x30, 0xFF) -> single RLE run of 1024 (0x00000400)
        for (int i = 0; i < rawRgba.length; i += 4) {
            rawRgba[i] = 0x10;
            rawRgba[i + 1] = 0x20;
            rawRgba[i + 2] = 0x30;
            rawRgba[i + 3] = (byte) 0xFF;
        }

        byte[] encoded = HonorAppIconEncoder.encode(pkg, appName, width, height, rawRgba);

        byte[] pkgBytes = pkg.getBytes(StandardCharsets.UTF_8);
        byte[] appBytes = appName.getBytes(StandardCharsets.UTF_8);
        byte[] expectedSha = HonorAppIconEncoder.sha256(rawRgba);

        int offset = 0;
        // 1. pkgLen (1 byte = 25)
        Assert.assertEquals((byte) pkgBytes.length, encoded[offset++]);
        // 2. pkgName UTF-8
        Assert.assertArrayEquals(pkgBytes, Arrays.copyOfRange(encoded, offset, offset + pkgBytes.length));
        offset += pkgBytes.length;
        // 3. appLen (1 byte = 8: "QQ" 2B + "邮箱" 6B)
        Assert.assertEquals((byte) appBytes.length, encoded[offset++]);
        // 4. appName UTF-8
        Assert.assertArrayEquals(appBytes, Arrays.copyOfRange(encoded, offset, offset + appBytes.length));
        offset += appBytes.length;
        // 5. width uint16 LE (32 -> 0x20, 0x00)
        Assert.assertArrayEquals(new byte[]{0x20, 0x00}, Arrays.copyOfRange(encoded, offset, offset + 2));
        offset += 2;
        // 6. height uint16 LE (32 -> 0x20, 0x00)
        Assert.assertArrayEquals(new byte[]{0x20, 0x00}, Arrays.copyOfRange(encoded, offset, offset + 2));
        offset += 2;
        // 7. colorConfig (ARGB_8888 = 0x02)
        Assert.assertEquals(HonorAppIconEncoder.COLOR_CONFIG_ARGB_8888, encoded[offset++]);
        // 8. 32-byte raw SHA-256 of raw RGBA
        Assert.assertArrayEquals(expectedSha, Arrays.copyOfRange(encoded, offset, offset + 32));
        offset += 32;
        // 9. Compressed BGRA payload (12 bytes for solid 1024-pixel image)
        byte[] expectedPayload = new byte[]{
                (byte) 0x89, 0x67, 0x45, 0x23,
                0x30, 0x20, 0x10, (byte) 0xFF,
                0x00, 0x04, 0x00, 0x00,
        };
        Assert.assertArrayEquals(expectedPayload, Arrays.copyOfRange(encoded, offset, encoded.length));
    }
}
