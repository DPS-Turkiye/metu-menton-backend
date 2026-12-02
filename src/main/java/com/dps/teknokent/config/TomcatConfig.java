package com.dps.teknokent.config;

import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The browser calls the API directly, so its own Accept-Language header reaches Tomcat. Tomcat refuses a header
 * listing more than 10 locales, and it refuses before the CORS filter runs: the reply carries no
 * Access-Control-Allow-Origin, and the browser reports it as an unreachable server. A browser with several
 * languages and their regional variants passes 10 easily. The header stays bounded by the request header size limit.
 */
@Configuration
public class TomcatConfig {

	static final int MAX_LOCALE_COUNT = 100;

	@Bean
	WebServerFactoryCustomizer<TomcatServletWebServerFactory> acceptLanguageLocaleLimit() {
		return factory -> factory.addConnectorCustomizers(connector -> connector.setMaxLocaleCount(MAX_LOCALE_COUNT));
	}
}
