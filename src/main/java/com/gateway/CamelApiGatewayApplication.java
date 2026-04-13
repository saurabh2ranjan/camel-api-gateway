package com.gateway;

import com.gateway.config.GatewayConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(GatewayConfig.class)
public class CamelApiGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(CamelApiGatewayApplication.class, args);
    }
}
