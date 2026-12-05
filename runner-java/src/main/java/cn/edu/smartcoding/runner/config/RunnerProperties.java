package cn.edu.smartcoding.runner.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The token is server-side configuration, never a student-program environment variable. */
@ConfigurationProperties(prefix = "runner")
public record RunnerProperties(String serviceToken) {
    public static final int MAX_REQUEST_BYTES = 4 * 1024 * 1024;
}
