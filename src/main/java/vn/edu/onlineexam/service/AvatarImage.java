package vn.edu.onlineexam.service;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

final class AvatarImage {
    static final int MAX_INPUT = 5 * 1024 * 1024;
    static final int MAX_OUTPUT = 512 * 1024;
    private static final int SIDE = 512;
    private static final long MAX_PIXELS = 20_000_000;

    private AvatarImage() {}

    static byte[] normalize(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_INPUT + 1);
        if (bytes.length > MAX_INPUT) throw new IllegalArgumentException("Ảnh đại diện tối đa 5 MB.");
        BufferedImage source;
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw invalid();
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"JPEG".equalsIgnoreCase(format) && !"PNG".equalsIgnoreCase(format)) throw invalid();
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || (long) width * height > MAX_PIXELS) {
                    throw new IllegalArgumentException("Ảnh vượt giới hạn 20 megapixel.");
                }
                int sample = Math.max(1, Math.min(width, height) / (SIDE * 2));
                var params = reader.getDefaultReadParam();
                params.setSourceSubsampling(sample, sample, 0, 0);
                source = reader.read(0, params);
            } finally { reader.dispose(); }
        } catch (IOException | IndexOutOfBoundsException failed) {
            throw invalid();
        }

        var normalized = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB);
        var g = normalized.createGraphics();
        try {
            int width = source.getWidth(), height = source.getHeight();
            int crop = Math.min(width, height);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, SIDE, SIDE);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.transform(orientationTransform(orientation(bytes)));
            g.drawImage(source, 0, 0, SIDE, SIDE, (width-crop)/2, (height-crop)/2,
                    (width-crop)/2+crop, (height-crop)/2+crop, null);
        } finally {
            g.dispose();
            source.flush();
        }
        var output = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("JPEG").next();
        try (var stream = new MemoryCacheImageOutputStream(output)) {
            writer.setOutput(stream);
            var params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            params.setCompressionQuality(.82f);
            writer.write(null, new IIOImage(normalized, null, null), params);
        } finally {
            writer.dispose();
            normalized.flush();
        }
        if (output.size() > MAX_OUTPUT) throw invalid();
        return output.toByteArray();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Tệp ảnh không hợp lệ. Hãy chọn ảnh JPG hoặc PNG.");
    }

    private static int orientation(byte[] bytes) {
        var image = ByteBuffer.wrap(bytes);
        if (bytes.length > 8 && image.getShort(0) == (short) 0xffd8) {
            for (int i = 2; i + 4 <= bytes.length;) {
                if (Byte.toUnsignedInt(bytes[i++]) != 0xff) break;
                while (i < bytes.length && Byte.toUnsignedInt(bytes[i]) == 0xff) i++;
                if (i + 3 > bytes.length) break;
                int marker = Byte.toUnsignedInt(bytes[i++]);
                if (marker == 0xda || marker == 0xd9) break;
                int length = Short.toUnsignedInt(image.getShort(i));
                if (length < 2 || length > bytes.length - i) break;
                if (marker == 0xe1 && length >= 16 && image.getInt(i+2) == 0x45786966
                        && image.getShort(i+6) == 0) return tiff(image, i+8, length-8);
                i += length;
            }
        } else if (bytes.length > 8 && image.getLong(0) == 0x89504e470d0a1a0aL) {
            for (int i = 8; i + 12 <= bytes.length;) {
                int length = image.getInt(i);
                if (length < 0 || length > bytes.length - i - 12) break;
                if (image.getInt(i+4) == 0x65584966) return tiff(image, i+8, length);
                i += length + 12;
            }
        }
        return 1;
    }

    private static int tiff(ByteBuffer image, int start, int length) {
        if (length < 8) return 1;
        var tiff = image.slice(start, length);
        short order = tiff.getShort(0);
        if (order == 0x4949) tiff.order(ByteOrder.LITTLE_ENDIAN);
        else if (order != 0x4d4d) return 1;
        if (tiff.getShort(2) != 42) return 1;
        int offset = tiff.getInt(4);
        if (offset < 8 || offset > length - 2) return 1;
        int count = Short.toUnsignedInt(tiff.getShort(offset));
        if (count > (length-offset-2)/12) return 1;
        for (int i = offset + 2; count-- > 0; i += 12) {
            if (tiff.getShort(i) == 0x112 && tiff.getShort(i+2) == 3 && tiff.getInt(i+4) == 1) {
                int value = tiff.getShort(i+8);
                return value >= 1 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    private static AffineTransform orientationTransform(int value) {
        return switch (value) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, SIDE, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, SIDE, SIDE);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, SIDE);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, SIDE, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, SIDE, SIDE);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, SIDE);
            default -> new AffineTransform();
        };
    }
}
