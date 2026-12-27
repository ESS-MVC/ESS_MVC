package com.ess.modules.auth.service;

import com.ess.config.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit Tests cho TokenBlacklistService (Jira ESS-68 AC 4)")
class TokenBlacklistServiceTest {

    @Mock
    private JwtTokenProvider jwtTokenProvider;

    private TokenBlacklistService blacklistService;

    @BeforeEach
    void setUp() {
        blacklistService = new TokenBlacklistService(jwtTokenProvider);
    }

    @Test
    @DisplayName("TC-BL-01: Thu hồi token hợp lệ thành công và kiểm tra isBlacklisted trả về true")
    void blacklistToken_ValidToken_SuccessfullyBlacklisted() {
        String token = "valid.jwt.token";
        when(jwtTokenProvider.getRemainingExpirationMs(token)).thenReturn(1800000L); // 30 phút

        blacklistService.blacklistToken(token);

        assertTrue(blacklistService.isBlacklisted(token));
        assertEquals(1, blacklistService.getBlacklistSize());
    }

    @Test
    @DisplayName("TC-BL-02: Thu hồi token có tiền tố 'Bearer ' tự động chuẩn hóa chuỗi")
    void blacklistToken_BearerPrefix_StripsPrefixAndBlacklists() {
        String rawToken = "raw.jwt.token";
        String bearerToken = "Bearer raw.jwt.token";
        when(jwtTokenProvider.getRemainingExpirationMs(rawToken)).thenReturn(3600000L);

        blacklistService.blacklistToken(bearerToken);

        assertTrue(blacklistService.isBlacklisted(rawToken));
        assertTrue(blacklistService.isBlacklisted(bearerToken)); // isBlacklisted cũng hỗ trợ kiểm tra kèm Bearer
        assertEquals(1, blacklistService.getBlacklistSize());
    }

    @Test
    @DisplayName("TC-BL-03: Bỏ qua khi token truyền vào null hoặc rỗng")
    void blacklistToken_NullOrBlank_DoesNotStore() {
        blacklistService.blacklistToken(null);
        blacklistService.blacklistToken("   ");

        assertFalse(blacklistService.isBlacklisted(null));
        assertFalse(blacklistService.isBlacklisted("   "));
        assertEquals(0, blacklistService.getBlacklistSize());
        verifyNoInteractions(jwtTokenProvider);
    }

    @Test
    @DisplayName("TC-BL-04: Token chưa đăng xuất kiểm tra isBlacklisted trả về false")
    void isBlacklisted_NonExistentToken_ReturnsFalse() {
        assertFalse(blacklistService.isBlacklisted("unrevoked.jwt.token"));
    }

    @Test
    @DisplayName("TC-BL-05: Token hết hạn tự nhiên sẽ tự động dọn dẹp (Lazy Purge) khi gọi isBlacklisted")
    void isBlacklisted_ExpiredToken_AutoPurgesAndReturnsFalse() {
        String token = "expired.jwt.token";
        // Giả lập token hết hạn ngay lập tức
        when(jwtTokenProvider.getRemainingExpirationMs(token)).thenReturn(1L);

        blacklistService.blacklistToken(token);
        assertEquals(1, blacklistService.getBlacklistSize());

        // Đợi 10ms để token quá hạn
        try {
            Thread.sleep(10);
        } catch (InterruptedException ignored) {}

        // Kiểm tra -> token đã quá hạn -> tự dọn khỏi Map và trả về false
        assertFalse(blacklistService.isBlacklisted(token));
        assertEquals(0, blacklistService.getBlacklistSize());
    }

    @Test
    @DisplayName("TC-BL-06: Hàm purgeExpiredTokens dọn dẹp hàng loạt các token đã quá hạn")
    void purgeExpiredTokens_RemovesExpiredEntries() {
        String token1 = "expired.token.1";
        String token2 = "valid.token.2";

        when(jwtTokenProvider.getRemainingExpirationMs(token1)).thenReturn(1L);
        when(jwtTokenProvider.getRemainingExpirationMs(token2)).thenReturn(600000L); // 10 phút

        blacklistService.blacklistToken(token1);
        blacklistService.blacklistToken(token2);
        assertEquals(2, blacklistService.getBlacklistSize());

        try {
            Thread.sleep(10);
        } catch (InterruptedException ignored) {}

        blacklistService.purgeExpiredTokens();

        assertEquals(1, blacklistService.getBlacklistSize());
        assertTrue(blacklistService.isBlacklisted(token2));
        assertFalse(blacklistService.isBlacklisted(token1));
    }

    @Test
    @DisplayName("TC-BL-07: Hàm clear xóa sạch toàn bộ blacklist trong bộ nhớ")
    void clear_EmptiesBlacklist() {
        String token = "test.token";
        when(jwtTokenProvider.getRemainingExpirationMs(token)).thenReturn(60000L);

        blacklistService.blacklistToken(token);
        assertEquals(1, blacklistService.getBlacklistSize());

        blacklistService.clear();
        assertEquals(0, blacklistService.getBlacklistSize());
    }
}

