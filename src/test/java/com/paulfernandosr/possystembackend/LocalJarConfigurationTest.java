package com.paulfernandosr.possystembackend;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class LocalJarConfigurationTest {
    @Test
    void loadsLocalConnectionAndGiftConfigurationFromAnExternalFile() {
        new ApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader(new ClassPathResource("application-local.yml")))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "spring.profiles.active=local",
                        "spring.config.additional-location=file:./src/main/resources/application-local.yml")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var environment = context.getEnvironment();
                    assertThat(environment.getActiveProfiles()).contains("local");
                    assertThat(context.getClassLoader().getResource("application-local.yml")).isNull();
                    assertThat(environment.getProperty("spring.datasource.url")).startsWith("jdbc:postgresql://");
                    assertThat(environment.getProperty("imbasac.sales.fiscal-gifts.enabled", Boolean.class)).isNotNull();
                    assertThat(context.containsBean("dataSource")).isFalse();
                });
    }
}
