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
package org.springframework.content.renditions;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.content.commons.renditions.RenditionProvider;
import org.springframework.content.commons.renditions.RenditionService;
import org.springframework.content.renditions.loader.ExternalRenditionProviderLoader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link RefreshableRenditionService}, against a real bean factory.
 *
 * @author marcobelligoli
 */
class RefreshableRenditionServiceTest {

    private static final String TEXT = "text/plain";
    private static final String HTML = "text/html";
    private static final String PDF = "application/pdf";
    private static final String PNG = "image/png";

    /** Threads that created a {@link TestProvider}, in creation order. */
    private static final Queue<Thread> CREATION_THREADS = new ConcurrentLinkedQueue<>();

    private final DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
    private final ExternalRenditionProviderLoader loaderA = new PrefixLoader("a_");
    private final ExternalRenditionProviderLoader loaderB = new PrefixLoader("b_");

    @BeforeEach
    void setUp() {

        CREATION_THREADS.clear();
    }

    private RefreshableRenditionService newService() {

        return new RefreshableRenditionService(beanFactory, List.of(loaderA, loaderB));
    }

    private void register(String name, String consumes, String produces) {

        beanFactory.registerBeanDefinition(name, BeanDefinitionBuilder.genericBeanDefinition(TestProvider.class)
                                                                      .addConstructorArgValue(name)
                                                                      .addConstructorArgValue(consumes)
                                                                      .addConstructorArgValue(produces)
                                                                      .getBeanDefinition());
    }

    private void registerFailing(String name) {

        beanFactory.registerBeanDefinition(name, BeanDefinitionBuilder.genericBeanDefinition(FailingProvider.class).getBeanDefinition());
    }

    private static String read(InputStream in) throws IOException {

        assertNotNull(in);
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    @Nested
    @DisplayName("Visibility of the providers")
    class Visibility {

        @Test
        @DisplayName("uses the providers declared when it is created")
        void usesStaticProviders() throws IOException {

            register("static", TEXT, PNG);

            RefreshableRenditionService service = newService();

            assertTrue(service.canConvert(TEXT, PNG));
            assertArrayEquals(new String[] {PNG}, service.conversions(TEXT));
            assertEquals("static", read(service.convert(TEXT, new ByteArrayInputStream(new byte[0]), PNG)));
        }

        @Test
        @DisplayName("uses a provider registered after its creation once refreshed")
        void usesProviderRegisteredLater() throws IOException {

            RefreshableRenditionService service = newService();
            register("a_html", HTML, PDF);

            assertFalse(service.canConvert(HTML, PDF));

            service.refresh();

            assertTrue(service.canConvert(HTML, PDF));
            assertArrayEquals(new String[] {PDF}, service.conversions(HTML));
            assertEquals("a_html", read(service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF)));
        }

        @Test
        @DisplayName("stops using a provider removed before a refresh")
        void stopsUsingRemovedProvider() {

            register("a_html", HTML, PDF);
            RefreshableRenditionService service = newService();
            assertTrue(service.canConvert(HTML, PDF));

            beanFactory.removeBeanDefinition("a_html");
            service.refresh();

            assertFalse(service.canConvert(HTML, PDF));
            assertEquals(0, service.conversions(HTML).length);
            assertNull(service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF));
        }

        @Test
        @DisplayName("does not create providers in the calling thread")
        void doesNotCreateProvidersOnCall() {

            RefreshableRenditionService service = newService();
            register("a_html", HTML, PDF);

            service.canConvert(HTML, PDF);
            service.conversions(HTML);
            service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF);

            assertFalse(beanFactory.containsSingleton("a_html"));
            assertTrue(CREATION_THREADS.isEmpty());
        }

        @Test
        @DisplayName("uses the providers of the parent bean factory")
        void usesProvidersOfTheParentBeanFactory() throws IOException {

            register("parent_provider", HTML, PDF);
            DefaultListableBeanFactory child = new DefaultListableBeanFactory(beanFactory);
            child.registerBeanDefinition("child_provider", BeanDefinitionBuilder.genericBeanDefinition(TestProvider.class)
                                                                                .addConstructorArgValue("child_provider")
                                                                                .addConstructorArgValue(TEXT)
                                                                                .addConstructorArgValue(PNG)
                                                                                .getBeanDefinition());

            RefreshableRenditionService service = new RefreshableRenditionService(child, List.of(loaderA, loaderB));

            assertEquals(List.of("child_provider", "parent_provider"), service.getRenditionProviderNames());
            assertTrue(service.canConvert(HTML, PDF));
            assertEquals("parent_provider", read(service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF)));
        }

        @Test
        @DisplayName("leaves out the providers that are not autowire candidates")
        void leavesOutProvidersThatAreNotAutowireCandidates() {

            register("static", TEXT, PNG);
            AbstractBeanDefinition hidden = BeanDefinitionBuilder.genericBeanDefinition(TestProvider.class)
                                                                 .addConstructorArgValue("hidden")
                                                                 .addConstructorArgValue(HTML)
                                                                 .addConstructorArgValue(PDF)
                                                                 .getBeanDefinition();
            hidden.setAutowireCandidate(false);
            beanFactory.registerBeanDefinition("hidden", hidden);

            RefreshableRenditionService service = newService();

            assertEquals(List.of("static"), service.getRenditionProviderNames());
            assertFalse(service.canConvert(HTML, PDF));
        }

        @Test
        @DisplayName("current() keeps the providers of the time it was called")
        void currentIsStable() {

            register("a_html", HTML, PDF);
            RefreshableRenditionService service = newService();
            RenditionService current = service.current();

            beanFactory.removeBeanDefinition("a_html");
            service.refresh();

            assertTrue(current.canConvert(HTML, PDF));
            assertFalse(service.canConvert(HTML, PDF));
            assertSame(service.current(), service.current());
        }
    }

    @Nested
    @DisplayName("Matching order")
    class MatchingOrder {

        @Test
        @DisplayName("is static providers first, then by loader order and bean name")
        void isDeterministic() {

            register("static_b", TEXT, PNG);
            register("static_a", TEXT, PNG);
            register("b_1", HTML, PDF);
            register("a_2", HTML, PDF);
            register("a_1", HTML, PDF);

            RefreshableRenditionService service = newService();

            assertEquals(List.of("static_b", "static_a", "a_1", "a_2", "b_1"), service.getRenditionProviderNames());
        }

        @Test
        @DisplayName("honours @Order on statically declared providers")
        void honoursOrderOfStaticProviders() {

            register("static_unordered", TEXT, PNG);
            beanFactory.registerBeanDefinition("static_ordered", BeanDefinitionBuilder.genericBeanDefinition(OrderedProvider.class).getBeanDefinition());

            RefreshableRenditionService service = newService();

            assertEquals(List.of("static_ordered", "static_unordered"), service.getRenditionProviderNames());
        }

        @Test
        @DisplayName("honours @Order on the @Bean methods of statically declared providers")
        void honoursOrderOfBeanMethods() throws IOException {

            try (var context = new AnnotationConfigApplicationContext(BeanMethodOrderConfig.class)) {
                RefreshableRenditionService service = new RefreshableRenditionService(context.getBeanFactory(), List.of());

                assertEquals(List.of("ordered", "unordered"), service.getRenditionProviderNames());
                assertEquals("ordered", read(service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF)));
            }
        }

        @Test
        @DisplayName("does not change when a provider is removed and registered again")
        void isStableAcrossRefreshes() throws IOException {

            register("a_html", HTML, PDF);
            register("b_html", HTML, PDF);
            RefreshableRenditionService service = newService();
            assertEquals("a_html", read(service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF)));

            beanFactory.removeBeanDefinition("a_html");
            register("a_html", HTML, PDF);
            service.refresh();

            assertEquals(List.of("a_html", "b_html"), service.getRenditionProviderNames());
            assertEquals("a_html", read(service.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF)));
        }
    }

    @Nested
    @DisplayName("Providers that cannot be created")
    class CreationErrors {

        @Test
        @DisplayName("are left out by a refresh, and the other providers remain usable")
        void areSkippedOnRefresh() {

            register("static", TEXT, PNG);
            RefreshableRenditionService service = newService();
            registerFailing("a_broken");
            register("b_html", HTML, PDF);

            Logger logger = (Logger) LoggerFactory.getLogger(RefreshableRenditionService.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                service.refresh();
            }
            finally {
                logger.detachAppender(appender);
            }

            assertEquals(List.of("static", "b_html"), service.getRenditionProviderNames());
            assertTrue(service.canConvert(TEXT, PNG));
            assertTrue(service.canConvert(HTML, PDF));
            assertTrue(appender.list.stream()
                                    .anyMatch(event -> event.getLevel() == Level.ERROR
                                                       && event.getFormattedMessage().contains("a_broken")
                                                       && event.getThrowableProxy() != null),
                       () -> "Expected an ERROR log for a_broken, got " + appender.list);
        }

        @Test
        @DisplayName("make the creation fail when declared statically")
        void failCreationWhenStatic() {

            registerFailing("static_broken");

            assertThrows(BeansException.class, RefreshableRenditionServiceTest.this::newService);
        }

        @Test
        @DisplayName("are left out at creation when registered by a loader")
        void areSkippedAtCreationWhenLoaded() {

            registerFailing("a_broken");
            register("static", TEXT, PNG);

            RefreshableRenditionService service = newService();

            assertEquals(List.of("static"), service.getRenditionProviderNames());
        }
    }

    @Test
    @DisplayName("conversions running during refreshes never fail and never create providers")
    void concurrentRefreshes() throws Exception {

        register("static", TEXT, PNG);
        register("a_html", HTML, PDF);
        RefreshableRenditionService service = newService();
        CREATION_THREADS.clear();

        Queue<Throwable> errors = new ConcurrentLinkedQueue<>();
        AtomicBoolean stop = new AtomicBoolean();
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            Future<Thread> refresher = pool.submit(() -> {
                for (int i = 0; i < 300; i++) {
                    beanFactory.removeBeanDefinition("a_html");
                    service.refresh();
                    register("a_html", HTML, PDF);
                    service.refresh();
                }
                stop.set(true);
                return Thread.currentThread();
            });
            List<Future<?>> callers = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                callers.add(pool.submit(() -> {
                    while (!stop.get()) {
                        try {
                            assertTrue(service.canConvert(TEXT, PNG));
                            assertNotNull(service.convert(TEXT, new ByteArrayInputStream(new byte[0]), PNG));
                            service.conversions(HTML);
                            RenditionService current = service.current();
                            if (current.canConvert(HTML, PDF)) {
                                assertNotNull(current.convert(HTML, new ByteArrayInputStream(new byte[0]), PDF));
                            }
                        }
                        catch (Throwable t) {
                            errors.add(t);
                            return;
                        }
                    }
                }));
            }

            Thread refresherThread = refresher.get(60, TimeUnit.SECONDS);
            for (Future<?> caller : callers) {
                caller.get(60, TimeUnit.SECONDS);
            }

            assertTrue(errors.isEmpty(), () -> "Errors during refresh: " + errors);
            assertFalse(CREATION_THREADS.isEmpty());
            assertEquals(Set.of(refresherThread), Set.copyOf(CREATION_THREADS));
        }
        finally {
            pool.shutdownNow();
        }
    }

    /**
     * Provider that answers with its bean name and records the thread that created it.
     */
    public static class TestProvider implements RenditionProvider {

        private final String name;
        private final String consumes;
        private final String produces;

        public TestProvider(String name, String consumes, String produces) {

            this.name = name;
            this.consumes = consumes;
            this.produces = produces;
            CREATION_THREADS.add(Thread.currentThread());
        }

        @Override
        public String consumes() {

            return consumes;
        }

        @Override
        public String[] produces() {

            return new String[] {produces};
        }

        @Override
        public InputStream convert(InputStream fromInputSource, String toMimeType) {

            return new ByteArrayInputStream(name.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Provider with an explicit order.
     */
    @Order(1)
    public static class OrderedProvider extends TestProvider {

        public OrderedProvider() {

            super("ordered", TEXT, PNG);
        }
    }

    /**
     * Two providers for the same conversion: the one with {@code @Order} on its {@code @Bean}
     * method is declared last.
     */
    @Configuration(proxyBeanMethods = false)
    static class BeanMethodOrderConfig {

        @Bean
        TestProvider unordered() {

            return new TestProvider("unordered", HTML, PDF);
        }

        @Bean
        @Order(1)
        TestProvider ordered() {

            return new TestProvider("ordered", HTML, PDF);
        }
    }

    /**
     * Provider that cannot be created.
     */
    public static class FailingProvider implements RenditionProvider {

        public FailingProvider() {

            throw new IllegalStateException("cannot create provider");
        }

        @Override
        public String consumes() {

            return TEXT;
        }

        @Override
        public String[] produces() {

            return new String[] {PNG};
        }

        @Override
        public InputStream convert(InputStream fromInputSource, String toMimeType) {

            return null;
        }
    }

    /**
     * Loader that owns the providers whose bean name starts with a prefix.
     */
    private record PrefixLoader(String prefix) implements ExternalRenditionProviderLoader {

        @Override
        public void loadBeans() {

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
}
