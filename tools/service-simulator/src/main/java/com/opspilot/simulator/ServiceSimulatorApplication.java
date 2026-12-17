package com.opspilot.simulator;

import java.net.InetAddress;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@SpringBootApplication
public class ServiceSimulatorApplication {
    public static void main(String[] args) {
        SpringApplication.run(ServiceSimulatorApplication.class, args);
    }

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> loopbackOnly() {
        return factory -> factory.setAddress(InetAddress.ofLiteral("127.0.0.1"));
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskExecutor delayedResponses() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("simulator-delay-");
        executor.setAwaitTerminationSeconds(2);
        return executor;
    }
}
