/*
 * Copyright (c) 2026 Intesys S.r.l. and the Spring Content contributors
 *
 * This file is part of Spring Content.
 *
 * Spring Content is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Spring Content is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Spring Content.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.springframework.content.renditions.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.content.commons.renditions.RenditionProvider;
import org.springframework.content.commons.renditions.RenditionService;
import org.springframework.content.renditions.RefreshableRenditionService;
import org.springframework.content.renditions.loader.ExternalRenditionProviderLoader;
import org.springframework.content.renditions.loader.ExternalRenditionProviderLoaderExecutor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.MapPropertySource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the wiring of {@link RenditionsConfiguration}: rendition service, loaders and executor.
 *
 * @author marcobelligoli
 */
class RenditionsConfigurationTest {

    private static final String HTML = "text/html";
    private static final String PDF = "application/pdf";

    private static AnnotationConfigApplicationContext context(boolean loadersActive) {

        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment()
               .getPropertySources()
               .addFirst(new MapPropertySource("test", Map.of("spring.content.renditions.loaders.active", String.valueOf(loadersActive))));
        context.register(RenditionsConfiguration.class, LoaderConfiguration.class);
        context.refresh();
        return context;
    }

    private static String convertHtml(RenditionService service) throws IOException {

        InputStream rendition = service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF);
        assertNotNull(rendition);
        return new String(rendition.readAllBytes(), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("providers loaded at startup are used from the start")
    void usesProvidersLoadedAtStartup() throws IOException {

        try (var context = context(true)) {
            RenditionService service = context.getBean(RenditionService.class);

            assertInstanceOf(RefreshableRenditionService.class, service);
            assertTrue(service.canConvert(HTML, PDF));
            assertEquals("zeta_html", convertHtml(service));
        }
    }

    @Test
    @DisplayName("with loading at startup disabled, an explicit loading makes the providers usable")
    void explicitLoadingRefreshesTheService() throws IOException {

        try (var context = context(false)) {
            RenditionService service = context.getBean(RenditionService.class);
            assertFalse(service.canConvert(HTML, PDF));
            assertEquals(0, service.conversions(HTML).length);
            assertNull(service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF));
            // statically declared renderers are available anyway
            assertTrue(service.canConvert("image/jpeg", "image/png"));

            context.getBean(ExternalRenditionProviderLoaderExecutor.class).loadExternalRenditionProviders();

            assertTrue(service.canConvert(HTML, PDF));
            assertArrayEquals(new String[] {PDF}, service.conversions(HTML));
            assertEquals("zeta_html", convertHtml(service));
            assertTrue(service.canConvert("image/jpeg", "image/png"));
        }
    }

    @Test
    @DisplayName("loader providers follow the @Order of the loader beans, after the static providers")
    void loaderProvidersFollowTheLoaderOrder() {

        try (var context = context(true)) {
            // re-register zeta_html after alpha_html: alpha_html now comes first both by name and by registration
            context.removeBeanDefinition("zeta_html");
            context.getBean(ExternalRenditionProviderLoaderExecutor.class).loadExternalRenditionProviders();
            List<String> names = context.getBean(RefreshableRenditionService.class).getRenditionProviderNames();

            // only the loader order (@Order(1) on the zeta loader bean) puts zeta_html first
            assertEquals(List.of("zeta_html", "alpha_html"), names.subList(names.size() - 2, names.size()));
            assertTrue(names.subList(0, names.size() - 2).stream().noneMatch(name -> name.endsWith("_html")));
        }
    }

    @Configuration
    static class LoaderConfiguration {

        @Bean
        @Order(2)
        ExternalRenditionProviderLoader alphaLoader(DefaultListableBeanFactory registry) {

            return new TestLoader(registry, "alpha_");
        }

        @Bean
        @Order(1)
        ExternalRenditionProviderLoader zetaLoader(DefaultListableBeanFactory registry) {

            return new TestLoader(registry, "zeta_");
        }
    }

    /**
     * Loader that registers one HTML to PDF provider, named after its prefix.
     */
    static class TestLoader implements ExternalRenditionProviderLoader {

        private final DefaultListableBeanFactory registry;
        private final String prefix;

        TestLoader(DefaultListableBeanFactory registry, String prefix) {

            this.registry = registry;
            this.prefix = prefix;
        }

        @Override
        public void loadBeans() {

            String beanName = prefix + "html";
            if (!registry.containsBeanDefinition(beanName)) {
                registry.registerBeanDefinition(beanName, BeanDefinitionBuilder.genericBeanDefinition(HtmlToPdfProvider.class)
                                                                               .addConstructorArgValue(beanName)
                                                                               .getBeanDefinition());
            }
        }

        @Override
        public String getLoaderName() {

            return prefix;
        }

        @Override
        public boolean ownsRenditionProvider(String beanName) {

            return beanName.startsWith(prefix);
        }
    }

    /**
     * Provider converting HTML to PDF, answering with its bean name.
     */
    public static class HtmlToPdfProvider implements RenditionProvider {

        private final String name;

        public HtmlToPdfProvider(String name) {

            this.name = name;
        }

        @Override
        public String consumes() {

            return HTML;
        }

        @Override
        public String[] produces() {

            return new String[] {PDF};
        }

        @Override
        public InputStream convert(InputStream fromInputSource, String toMimeType) {

            return new ByteArrayInputStream(name.getBytes(StandardCharsets.UTF_8));
        }
    }
}
