package io.github.chance722.modelgen.spring;

import io.github.chance722.modelgen.core.EndpointCollector;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * modelgen-starter 自动装配。
 *
 * <p>只在宿主是 Spring Boot MVC 项目（有 @RestController + RequestMappingHandlerMapping）时生效，
 * {@code modelgen.enabled=true}（默认 true，未配置也生效）。
 */
@AutoConfiguration
@ConditionalOnClass({RestController.class, RequestMappingHandlerMapping.class})
@ConditionalOnProperty(prefix = "modelgen", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(ModelgenProperties.class)
public class ModelgenAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(EndpointCollector.class)
    public SpringEndpointCollector springEndpointCollector(
            RequestMappingHandlerMapping mapping, ModelgenProperties props) {
        return new SpringEndpointCollector(mapping, props);
    }

    @Bean
    public ModelgenRunner modelgenRunner(EndpointCollector collector, ModelgenProperties props) {
        return new ModelgenRunner(collector, props);
    }
}
