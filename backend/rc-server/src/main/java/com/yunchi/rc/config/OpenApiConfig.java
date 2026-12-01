package com.yunchi.rc.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    public OpenAPI yunchiOpenApi() {
        return new OpenAPI().info(new Info()
                .title("云驰租车 API")
                .version("1.0.0")
                .description("云驰租车当前已实现接口的运行时文档"));
    }
}
