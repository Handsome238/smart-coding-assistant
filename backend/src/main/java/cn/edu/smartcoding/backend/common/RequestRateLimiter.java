package cn.edu.smartcoding.backend.common;

import cn.edu.smartcoding.backend.config.AppProperties;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Bounded, single-instance fixed-window limiter for the starter. */
@Component
public class RequestRateLimiter {
    private final Map<String, Window> windows = new HashMap<>();
    private final AppProperties properties;
    private final Clock clock;

    public RequestRateLimiter(AppProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public synchronized void check(String identity) {
        long minute = clock.instant().getEpochSecond() / 60;
        windows.entrySet().removeIf(entry -> entry.getValue().minute() < minute);
        Window existing = windows.get(identity);
        if ((existing != null && existing.count() >= properties.security().requestsPerMinute())
                || (existing == null && windows.size() >= 4096)) {
            throw new ApiException(429, "RATE_LIMITED", "请求过于频繁，请稍后重试", true, java.util.List.of());
        }
        windows.put(identity, new Window(minute, existing == null ? 1 : existing.count() + 1));
    }

    private record Window(long minute, int count) {}
}
