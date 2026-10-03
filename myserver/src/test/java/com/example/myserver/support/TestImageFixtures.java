package com.example.myserver.support;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import javax.imageio.ImageIO;

public final class TestImageFixtures {
    private static final String ONE_PIXEL_WEBP =
            "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA";

    private TestImageFixtures() {}

    public static byte[] jpeg() {
        return image("jpeg", 32, 24);
    }

    public static byte[] png() {
        return image("png", 32, 24);
    }

    public static byte[] image(String format, int width, int height) {
        int type = "jpeg".equalsIgnoreCase(format)
                ? BufferedImage.TYPE_INT_RGB
                : BufferedImage.TYPE_INT_ARGB;
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(235, 180, 90));
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(new Color(70, 120, 55));
            graphics.fillOval(width / 4, height / 4, Math.max(1, width / 2), Math.max(1, height / 2));
        } finally {
            graphics.dispose();
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, format, output)) {
                throw new IllegalStateException("No ImageIO writer for " + format);
            }
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static byte[] webp() {
        return Base64.getDecoder().decode(ONE_PIXEL_WEBP);
    }
}
