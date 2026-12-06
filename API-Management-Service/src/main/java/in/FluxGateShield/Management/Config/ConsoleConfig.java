package in.FluxGateShield.Management.Config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The unified admin console lives in src/main/resources/static/console/.
 * These redirects let you open it as http://localhost:8081/console
 */
@Configuration
public class ConsoleConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addRedirectViewController("/console", "/console/index.html");
        registry.addRedirectViewController("/console/", "/console/index.html");
        registry.addRedirectViewController("/", "/console/index.html");
        registry.addRedirectViewController("/index.html", "/console/index.html");
    }
}
