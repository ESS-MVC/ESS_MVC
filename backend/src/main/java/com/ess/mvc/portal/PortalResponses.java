package com.ess.mvc.portal;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

final class PortalResponses {
    private PortalResponses() {}

    static void privatePage(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    static ResponseEntity<byte[]> privateFile(ResponseEntity<byte[]> original) {
        return ResponseEntity.status(original.getStatusCode())
                .headers(original.getHeaders())
                .cacheControl(CacheControl.noStore())
                .body(original.getBody());
    }
}
