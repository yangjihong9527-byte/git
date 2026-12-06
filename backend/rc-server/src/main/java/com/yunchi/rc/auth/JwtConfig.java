package com.yunchi.rc.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.time.Clock;

@Configuration
public class JwtConfig {
    @Bean
    JwtIssuer jwtIssuer(Environment environment) {
        return new JwtIssuer(environment.getProperty("RC_JWT_KEYS"),
                environment.getProperty("RC_JWT_ACTIVE_KID"), Clock.systemUTC());
    }
}
