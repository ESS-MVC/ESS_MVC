package com.ess.modules.auth.service;

import com.ess.config.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dịch vụ thu hồi và quản lý danh sách đen Token (Token Blacklist).
 * Đáp ứng Acceptance Criteria 4 của Jira ESS-68: Đăng xuất an toàn và thu hồi token.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenBlacklistService {

    private final JwtTokenProvider jwtTokenProvider;

    // Lưu trữ token bị thu hồi cùng timestamp hết hạn tự nhiên (ms)
    // Key: JWT token, Value: Expiration timestamp in ms
    private final Map<String, Long> blacklist = new ConcurrentHashMap<>();

    /**
     * Thu hồi token (đưa vào blacklist) cho đến khi token tự hết hạn theo thời gian sống (TTL).
     * @param token Chuỗi JWT token (hỗ trợ cả dạng thô và kèm tiền tố "Bearer ")
     */
    public void blacklistToken(String token) {
        if (!StringUtils.hasText(token)) {
            return;
        }

        String rawToken = cleanToken(token);
        if (!StringUtils.hasText(rawToken)) {
            return;
        }

        try {
            long remainingMs = jwtTokenProvider.getRemainingExpirationMs(rawToken);
            if (remainingMs > 0) {
                long expiryTimestamp = System.currentTimeMillis() + remainingMs;
                blacklist.put(rawToken, expiryTimestamp);
                log.info("Token đã được đưa vào danh sách đen thu hồi thành công. Thời gian còn hiệu lực: {} giây", remainingMs / 1000);
            } else {
                log.debug("Token đã quá hạn tự nhiên, không cần lưu vào blacklist");
            }
        } catch (Exception ex) {
            long fallbackExpiry = System.currentTimeMillis() + jwtTokenProvider.getExpirationMs();
            blacklist.put(rawToken, fallbackExpiry);
            log.warn("Không trích xuất được thời hạn token, blacklist với thời gian mặc định: {}", ex.getMessage());
        }
    }

    /**
     * Kiểm tra xem token có nằm trong danh sách đen (đã đăng xuất / bị thu hồi) hay không.
     * Tự động xóa khỏi RAM nếu token đã quá hạn tự nhiên (Lazy Purge).
     * @param token Chuỗi JWT token
     * @return true nếu token bị thu hồi; false nếu token chưa bị thu hồi hoặc đã quá hạn tự nhiên
     */
    public boolean isBlacklisted(String token) {
        if (!StringUtils.hasText(token)) {
            return false;
        }

        String rawToken = cleanToken(token);
        Long expiryTimestamp = blacklist.get(rawToken);
        if (expiryTimestamp == null) {
            return false;
        }

        if (System.currentTimeMillis() > expiryTimestamp) {
            blacklist.remove(rawToken);
            return false;
        }

        return true;
    }

    /**
     * Tự động dọn dẹp các token đã hết hạn định kỳ mỗi 5 phút (300,000 ms).
     */
    @Scheduled(fixedRate = 300000)
    public void purgeExpiredTokens() {
        long now = System.currentTimeMillis();
        int initialSize = blacklist.size();
        blacklist.entrySet().removeIf(entry -> entry.getValue() <= now);
        int purged = initialSize - blacklist.size();
        if (purged > 0) {
            log.info("Đã dọn dẹp {} token hết hạn khỏi Blacklist bộ nhớ đệm", purged);
        }
    }

    /**
     * Lấy số lượng token đang bị thu hồi trong RAM (phục vụ giám sát và unit test).
     */
    public int getBlacklistSize() {
        return blacklist.size();
    }

    /**
     * Xóa toàn bộ blacklist (phục vụ reset trạng thái kiểm thử).
     */
    public void clear() {
        blacklist.clear();
    }

    private String cleanToken(String token) {
        String trimmed = token.trim();
        if (trimmed.startsWith("Bearer ")) {
            return trimmed.substring(7).trim();
        }
        return trimmed;
    }
}

