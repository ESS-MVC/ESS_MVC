package com.ess.common.util;

import com.lowagie.text.Font;
import com.lowagie.text.pdf.BaseFont;
import org.springframework.core.io.ClassPathResource;

import java.awt.Color;
import java.io.InputStream;

public final class VietnamesePdfFontHelper {

    private static final String REGULAR_FONT_PATH = "fonts/LiberationSans-Regular.ttf";
    private static final String BOLD_FONT_PATH = "fonts/LiberationSans-Bold.ttf";

    private static final BaseFont REGULAR_BASE_FONT = loadBaseFont(REGULAR_FONT_PATH);
    private static final BaseFont BOLD_BASE_FONT = loadBaseFont(BOLD_FONT_PATH);

    private VietnamesePdfFontHelper() {
    }

    public static Font regular(float size) {
        return buildFont(REGULAR_BASE_FONT, size, Font.NORMAL, Color.BLACK);
    }

    public static Font regular(float size, Color color) {
        return buildFont(REGULAR_BASE_FONT, size, Font.NORMAL, color);
    }

    public static Font bold(float size) {
        return buildFont(BOLD_BASE_FONT, size, Font.BOLD, Color.BLACK);
    }

    public static Font bold(float size, Color color) {
        return buildFont(BOLD_BASE_FONT, size, Font.BOLD, color);
    }

    private static Font buildFont(BaseFont cachedBaseFont, float size, int fallbackStyle, Color color) {
        if (cachedBaseFont != null) {
            return new Font(cachedBaseFont, size, Font.NORMAL, color);
        }
        return new Font(Font.HELVETICA, size, fallbackStyle, color);
    }

    private static BaseFont loadBaseFont(String resourcePath) {
        try {
            ClassPathResource resource = new ClassPathResource(resourcePath);
            if (resource.exists()) {
                try (InputStream is = resource.getInputStream()) {
                    byte[] fontBytes = is.readAllBytes();
                    return BaseFont.createFont(
                            resourcePath,
                            BaseFont.IDENTITY_H,
                            BaseFont.EMBEDDED,
                            true,
                            fontBytes,
                            null
                    );
                }
            }
        } catch (Exception ignored) {
            // Fallback to built-in Helvetica when embedded font resource is unavailable
        }
        return null;
    }
}
