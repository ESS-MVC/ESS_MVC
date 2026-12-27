package com.ess.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class JacksonConfig {

    /** Tu choi so thap phan cho truong so nguyen (vd: maxSlots = 2.5) thay vi tu dong cat thanh 2. */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer rejectFloatForIntegerCustomizer() {
        return builder -> builder.featuresToDisable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    }
}
