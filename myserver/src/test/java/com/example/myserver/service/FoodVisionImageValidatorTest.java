package com.example.myserver.service;

import com.example.myserver.exception.FoodImageTooLargeException;
import com.example.myserver.exception.InvalidFoodImageException;
import com.example.myserver.exception.UnsupportedFoodImageTypeException;
import com.example.myserver.support.TestImageFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FoodVisionImageValidatorTest {
    private final FoodVisionImageValidator validator = new FoodVisionImageValidator();

    @Test
    void acceptsAndDecodesJpegPngAndWebp() {
        assertValid("image/jpeg", TestImageFixtures.jpeg(), 32, 24);
        assertValid("image/png", TestImageFixtures.png(), 32, 24);
        assertValid("image/webp", TestImageFixtures.webp(), 1, 1);
    }

    @Test
    void rejectsNullEmptyUnsupportedAndMimeSpoofedFiles() {
        assertThatThrownBy(() -> validator.validate(null))
                .isInstanceOf(InvalidFoodImageException.class);
        assertThatThrownBy(() -> validator.validate(file("image/jpeg", new byte[0])))
                .isInstanceOf(InvalidFoodImageException.class);
        assertThatThrownBy(() -> validator.validate(file("image/gif", TestImageFixtures.png())))
                .isInstanceOf(UnsupportedFoodImageTypeException.class);
        assertThatThrownBy(() -> validator.validate(file("image/jpeg", TestImageFixtures.png())))
                .isInstanceOf(InvalidFoodImageException.class)
                .hasMessageContaining("Content-Type");
        assertThatThrownBy(() -> validator.validate(file("image/jpeg", new byte[] {
                (byte) 0xff, (byte) 0xd8, (byte) 0xff, 0x00, 0x01})))
                .isInstanceOf(InvalidFoodImageException.class);

        byte[] jpeg = TestImageFixtures.jpeg();
        byte[] truncatedJpeg = java.util.Arrays.copyOf(jpeg, jpeg.length / 2);
        assertThatThrownBy(() -> validator.validate(file("image/jpeg", truncatedJpeg)))
                .isInstanceOf(InvalidFoodImageException.class);
    }

    @Test
    void rejectsMoreThanExactTenMebibytesBeforeDecode() {
        byte[] oversized = new byte[FoodVisionImageValidator.MAX_BYTES + 1];
        oversized[0] = (byte) 0xff;
        oversized[1] = (byte) 0xd8;
        oversized[2] = (byte) 0xff;

        assertThatThrownBy(() -> validator.validate(file("image/jpeg", oversized)))
                .isInstanceOf(FoodImageTooLargeException.class);
    }

    @Test
    void rejectsOversizedDimensionsAndSubsamplesLargeAllowedDecode() {
        assertThatThrownBy(() -> validator.validate(file(
                "image/png", TestImageFixtures.image("png", FoodVisionImageValidator.MAX_AXIS + 1, 1))))
                .isInstanceOf(InvalidFoodImageException.class)
                .hasMessageContaining("해상도");

        byte[] allowedLarge = TestImageFixtures.image("png", FoodVisionImageValidator.MAX_AXIS, 128);
        ValidatedFoodImage image = validator.validate(file("image/png", allowedLarge));
        assertThat(image.width()).isEqualTo(FoodVisionImageValidator.MAX_AXIS);
        assertThat(image.height()).isEqualTo(128);
        assertThat(FoodVisionImageValidator.VALIDATION_DECODE_MAX_AXIS).isEqualTo(512);
    }

    private void assertValid(String contentType, byte[] bytes, int width, int height) {
        ValidatedFoodImage image = validator.validate(file(contentType, bytes));
        assertThat(image.mimeType().toString()).isEqualTo(contentType);
        assertThat(image.byteSize()).isEqualTo(bytes.length);
        assertThat(image.width()).isEqualTo(width);
        assertThat(image.height()).isEqualTo(height);
    }

    private static MockMultipartFile file(String contentType, byte[] bytes) {
        return new MockMultipartFile("image", "ignored-client-name", contentType, bytes);
    }
}
