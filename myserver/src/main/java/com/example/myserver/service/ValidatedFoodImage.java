package com.example.myserver.service;

import java.util.Arrays;
import org.springframework.util.MimeType;

public record ValidatedFoodImage(
        MimeType mimeType,
        byte[] bytes,
        int width,
        int height) {

    public ValidatedFoodImage {
        if (mimeType == null || bytes == null || bytes.length == 0 || width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Validated food image values are required.");
        }
        bytes = Arrays.copyOf(bytes, bytes.length);
    }

    @Override
    public byte[] bytes() {
        return Arrays.copyOf(bytes, bytes.length);
    }

    public int byteSize() {
        return bytes.length;
    }
}
