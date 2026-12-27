package com.ess.common.util;

import com.lowagie.text.Font;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.Color;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("[ESS-49] VietnamesePdfFontHelper BaseFont Cache Unit Tests")
class VietnamesePdfFontHelperTest {

    @Test
    @DisplayName("regular() and bold() reuse statically cached BaseFont instances across calls")
    void fontHelper_ReusesStaticallyCachedBaseFonts() {
        Font regular10 = VietnamesePdfFontHelper.regular(10f);
        Font regular12 = VietnamesePdfFontHelper.regular(12f, Color.DARK_GRAY);
        Font bold10 = VietnamesePdfFontHelper.bold(10f);
        Font bold14 = VietnamesePdfFontHelper.bold(14f, Color.WHITE);

        assertNotNull(regular10.getBaseFont());
        assertNotNull(bold10.getBaseFont());
        assertSame(regular10.getBaseFont(), regular12.getBaseFont(),
                "Regular BaseFont must be cached and reused instead of reloading TTF");
        assertSame(bold10.getBaseFont(), bold14.getBaseFont(),
                "Bold BaseFont must be cached and reused instead of reloading TTF");
        assertNotSame(regular10.getBaseFont(), bold10.getBaseFont(),
                "Regular and bold BaseFonts must remain distinct");
        assertEquals(12f, regular12.getSize());
        assertEquals(Color.WHITE, bold14.getColor());
    }
}
