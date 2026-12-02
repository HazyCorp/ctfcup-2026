package ctf.waterchip.config;

import java.util.List;

import ctf.waterchip.operator.AuthInterceptor;
import ctf.waterchip.operator.CurrentOperatorArgumentResolver;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final CurrentOperatorArgumentResolver currentOperatorArgumentResolver;

    public WebConfig(AuthInterceptor authInterceptor,
                     CurrentOperatorArgumentResolver currentOperatorArgumentResolver) {
        this.authInterceptor = authInterceptor;
        this.currentOperatorArgumentResolver = currentOperatorArgumentResolver;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns("/api/operators/register", "/api/operators/login");
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(currentOperatorArgumentResolver);
    }
}
