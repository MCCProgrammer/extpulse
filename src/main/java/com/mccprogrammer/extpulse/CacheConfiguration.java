package com.mccprogrammer.extpulse;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;

/**
 * Turns on {@code @Cacheable}. The caches and their limits are in application.yaml
 * ({@code spring.cache}).
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching
class CacheConfiguration {

}
