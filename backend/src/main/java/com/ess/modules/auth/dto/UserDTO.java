package com.ess.modules.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

import java.time.LocalDateTime;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDTO {
    private Long id;
    private String username;
    private String fullName;
    private String email;
    private String role;

    @JsonProperty("isLocked")
    private boolean isLocked;

    private int failedAttempts;
    private LocalDateTime lockedUntil;

    @JsonProperty("isLocked")
    public boolean isLocked() {
        return isLocked;
    }

    @JsonProperty("isLocked")
    public void setLocked(boolean locked) {
        this.isLocked = locked;
    }
}

