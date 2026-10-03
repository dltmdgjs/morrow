package com.example.myserver.service;

import com.example.myserver.exception.FoodImageTooLargeException;
import com.example.myserver.exception.InvalidFoodImageException;
import com.example.myserver.exception.UnsupportedFoodImageTypeException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageReadParam;
import javax.imageio.stream.ImageInputStream;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.multipart.MultipartFile;

@Component
public class FoodVisionImageValidator {
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    public static final int MAX_AXIS = 4096;
    public static final long MAX_PIXELS = 16_000_000L;
    static final int VALIDATION_DECODE_MAX_AXIS = 512;

    public ValidatedFoodImage validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidFoodImageException("음식 사진 파일이 비어 있습니다.");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new FoodImageTooLargeException();
        }

        SupportedImageType declaredType = SupportedImageType.fromContentType(file.getContentType());
        byte[] bytes = readBounded(file);
        SupportedImageType signatureType = SupportedImageType.fromSignature(bytes);
        if (signatureType == null || signatureType != declaredType) {
            throw new InvalidFoodImageException("파일의 실제 이미지 형식이 Content-Type과 일치하지 않습니다.");
        }

        ImageDimensions dimensions = decodeAndInspect(bytes, signatureType);
        return new ValidatedFoodImage(
                declaredType.mimeType,
                bytes,
                dimensions.width,
                dimensions.height);
    }

    private static byte[] readBounded(MultipartFile file) {
        try (InputStream input = file.getInputStream()) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new FoodImageTooLargeException();
            }
            if (bytes.length == 0) {
                throw new InvalidFoodImageException("음식 사진 파일이 비어 있습니다.");
            }
            return bytes;
        } catch (FoodImageTooLargeException | InvalidFoodImageException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new InvalidFoodImageException("음식 사진 파일을 읽을 수 없습니다.", exception);
        }
    }

    private static ImageDimensions decodeAndInspect(byte[] bytes, SupportedImageType expectedType) {
        ImageReader reader = null;
        try (ImageInputStream imageInput = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (imageInput == null) {
                throw new InvalidFoodImageException("음식 사진을 해석할 수 없습니다.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) {
                throw new InvalidFoodImageException("손상되었거나 지원하지 않는 이미지입니다.");
            }
            reader = readers.next();
            reader.addIIOReadWarningListener((source, warning) -> {
                throw new InvalidFoodImageException("손상된 이미지입니다.");
            });
            if (!expectedType.matchesFormat(reader.getFormatName())) {
                throw new InvalidFoodImageException("파일의 실제 이미지 형식이 Content-Type과 일치하지 않습니다.");
            }

            reader.setInput(imageInput, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            validateDimensions(width, height);

            int subsampling = Math.max(1,
                    (Math.max(width, height) + VALIDATION_DECODE_MAX_AXIS - 1)
                            / VALIDATION_DECODE_MAX_AXIS);
            ImageReadParam readParam = reader.getDefaultReadParam();
            readParam.setSourceSubsampling(subsampling, subsampling, 0, 0);
            BufferedImage decoded = reader.read(0, readParam);
            int decodedWidth = (width + subsampling - 1) / subsampling;
            int decodedHeight = (height + subsampling - 1) / subsampling;
            if (decoded == null
                    || decoded.getWidth() != decodedWidth
                    || decoded.getHeight() != decodedHeight
                    || decoded.getWidth() > VALIDATION_DECODE_MAX_AXIS
                    || decoded.getHeight() > VALIDATION_DECODE_MAX_AXIS) {
                throw new InvalidFoodImageException("손상된 이미지입니다.");
            }
            return new ImageDimensions(width, height);
        } catch (InvalidFoodImageException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw new InvalidFoodImageException("손상되었거나 해석할 수 없는 이미지입니다.", exception);
        } finally {
            if (reader != null) {
                reader.dispose();
            }
        }
    }

    private static void validateDimensions(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new InvalidFoodImageException("이미지 크기가 올바르지 않습니다.");
        }
        if (width > MAX_AXIS || height > MAX_AXIS || (long) width * height > MAX_PIXELS) {
            throw new InvalidFoodImageException("이미지 해상도가 너무 큽니다.");
        }
    }

    private record ImageDimensions(int width, int height) {}

    private enum SupportedImageType {
        JPEG("image/jpeg", "jpeg", "jpg") {
            @Override
            boolean hasSignature(byte[] bytes) {
                return bytes.length >= 3
                        && unsigned(bytes[0]) == 0xff
                        && unsigned(bytes[1]) == 0xd8
                        && unsigned(bytes[2]) == 0xff;
            }
        },
        PNG("image/png", "png") {
            private final int[] signature = {0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};

            @Override
            boolean hasSignature(byte[] bytes) {
                if (bytes.length < signature.length) return false;
                for (int index = 0; index < signature.length; index++) {
                    if (unsigned(bytes[index]) != signature[index]) return false;
                }
                return true;
            }
        },
        WEBP("image/webp", "webp") {
            @Override
            boolean hasSignature(byte[] bytes) {
                return bytes.length >= 12
                        && ascii(bytes, 0, "RIFF")
                        && ascii(bytes, 8, "WEBP");
            }
        };

        private final MimeType mimeType;
        private final java.util.Set<String> formatNames;

        SupportedImageType(String mimeType, String... formatNames) {
            this.mimeType = MimeTypeUtils.parseMimeType(mimeType);
            this.formatNames = java.util.Set.of(formatNames);
        }

        abstract boolean hasSignature(byte[] bytes);

        boolean matchesFormat(String formatName) {
            return formatName != null
                    && formatNames.contains(formatName.toLowerCase(java.util.Locale.ROOT));
        }

        static SupportedImageType fromContentType(String contentType) {
            if (contentType == null || contentType.isBlank()) {
                throw new UnsupportedFoodImageTypeException();
            }
            final MimeType parsed;
            try {
                parsed = MimeTypeUtils.parseMimeType(contentType);
            } catch (IllegalArgumentException exception) {
                throw new UnsupportedFoodImageTypeException();
            }
            for (SupportedImageType type : values()) {
                if (type.mimeType.getType().equalsIgnoreCase(parsed.getType())
                        && type.mimeType.getSubtype().equalsIgnoreCase(parsed.getSubtype())) {
                    return type;
                }
            }
            throw new UnsupportedFoodImageTypeException();
        }

        static SupportedImageType fromSignature(byte[] bytes) {
            for (SupportedImageType type : values()) {
                if (type.hasSignature(bytes)) return type;
            }
            return null;
        }

        static int unsigned(byte value) {
            return value & 0xff;
        }

        static boolean ascii(byte[] bytes, int offset, String expected) {
            for (int index = 0; index < expected.length(); index++) {
                if (bytes[offset + index] != (byte) expected.charAt(index)) return false;
            }
            return true;
        }
    }
}
