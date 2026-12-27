package com.ess.modules.constraint.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConstraintDTO {
    private String constraintCode;
    private String description;

    @Getter(onMethod_ = @JsonProperty("isHard"))
    @Setter(onMethod_ = {@JsonProperty("isHard"), @JsonAlias("hard")})
    private boolean isHard;

    private int penaltyWeight;

    /** Effective deployment choice, never writable by the native hard-constraint view. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String hc07Mode;

    @Getter(onMethod_ = @JsonProperty("isEnabled"))
    @Setter(onMethod_ = {@JsonProperty("isEnabled"), @JsonAlias("enabled")})
    private boolean isEnabled;
}
