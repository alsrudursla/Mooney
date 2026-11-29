package org.example.filter;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.IOException;
import java.time.Duration;

@Component
public class RateLimitFilter extends OncePerRequestFilter {
    // 전체 서버 기준 rate limiter (공유 bucket)
    private final Bucket bucket;

    // URL 인코딩 우회(/%6ffer 등)을 막기 위해 Spring MVC 와 동일한 PathPattern 으로 /offer 경로 판별
    private static final PathPattern OFFER_PATH =
            PathPatternParser.defaultInstance.parse("/offer/**");

    public RateLimitFilter() {
        // Consumer 최대 처리량(~235 msg/sec)을 고려해 초당 250건으로 제한
        Bandwidth limit = Bandwidth.builder()
                .capacity(250)
                .refillGreedy(250, Duration.ofSeconds(1))
                .build();

        this.bucket = Bucket.builder()
                .addLimit(limit)
                .build();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        // 토큰 1개 소비 가능하면 요청 통과
        if (bucket.tryConsume(1)) {
            filterChain.doFilter(request, response);
        } else {
            // 제한 초과 시 429 반환 (Backpressure 역할)
            response.setStatus(429);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("""
                {
                  "status": 429,
                  "message": "주문 요청량이 허용 한도를 초과했습니다. 잠시 후 다시 시도해주세요."
                }
                """);
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // /offer 주문 API가 아닌 요청(/actuator/**, 정적 리소스 등)은 필터 통과
        var path = ServletRequestPathUtils.parseAndCache(request)
                .pathWithinApplication();
        return !OFFER_PATH.matches(path);
    }
}
