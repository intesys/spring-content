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
package internal.org.springframework.content.fragments;

import internal.org.springframework.content.commons.renditions.RenditionServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.content.commons.annotations.MimeType;
import org.springframework.content.commons.renditions.RenditionProvider;
import org.springframework.content.commons.renditions.RenditionService;
import org.springframework.content.commons.store.ContentStore;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link RenderableImpl}.
 *
 * @author marcobelligoli
 */
class RenderableImplTest {

    private static final String JPEG = "image/jpeg";
    private static final String PNG = "image/png";

    private static AnnotationConfigApplicationContext context(boolean withRenditionService) {

        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean("provider", JpegToPngProvider.class);
        if (withRenditionService) {
            context.registerBean("renditionService", SnapshotRenditionService.class);
        }
        context.registerBean("renderable", RenderableImpl.class);
        context.refresh();
        return context;
    }

    @Test
    @DisplayName("is not destroyed when a provider bean definition is removed")
    void survivesProviderRemoval() {

        try (var context = context(true)) {
            RenderableImpl renderable = context.getBean(RenderableImpl.class);

            context.removeBeanDefinition("provider");

            assertTrue(context.getBeanFactory().containsSingleton("renderable"));
            assertSame(renderable, context.getBean("renderable"));
        }
    }

    @Test
    @DisplayName("without a rendition service bean, is not destroyed when a provider bean definition is removed")
    void survivesProviderRemovalWithFallbackService() {

        try (var context = context(false)) {
            RenderableImpl renderable = context.getBean(RenderableImpl.class);
            assertTrue(renderable.hasRendition(new Entity(JPEG), PNG));

            context.removeBeanDefinition("provider");

            assertTrue(context.getBeanFactory().containsSingleton("renderable"));
            assertSame(renderable, context.getBean("renderable"));
            // the fallback service keeps the providers it was built with
            assertTrue(renderable.hasRendition(new Entity(JPEG), PNG));
        }
    }

    @Test
    @DisplayName("is created when there are no providers")
    void createdWithoutProviders() {

        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean("renderable", RenderableImpl.class);
            context.refresh();

            assertFalse(context.getBean(RenderableImpl.class).hasRendition(new Entity(JPEG), PNG));
        }
    }

    @Test
    @DisplayName("runs canConvert and convert on the same snapshot of the rendition service")
    void usesTheSameSnapshotForBothCalls() throws IOException {

        try (var context = context(true)) {
            RenderableImpl renderable = context.getBean(RenderableImpl.class);
            @SuppressWarnings("unchecked")
            ContentStore<Object, String> store = mock(ContentStore.class);
            when(store.getContent(any())).thenReturn(new ByteArrayInputStream(new byte[0]));
            renderable.setContentStore(store);

            InputStream rendition = renderable.getRendition(new Entity(JPEG), PNG);

            assertArrayEquals("snapshot".getBytes(StandardCharsets.UTF_8), rendition.readAllBytes());
        }
    }

    @Test
    @DisplayName("uses the rendition service itself when current() returns null, as a mock does")
    void usesTheServiceWhenCurrentIsNull() throws IOException {

        RenditionService service = mock(RenditionService.class);
        when(service.canConvert(JPEG, PNG)).thenReturn(true);
        when(service.convert(eq(JPEG), any(), eq(PNG))).thenReturn(new ByteArrayInputStream("mock".getBytes(StandardCharsets.UTF_8)));
        @SuppressWarnings("unchecked")
        ContentStore<Object, String> store = mock(ContentStore.class);
        when(store.getContent(any())).thenReturn(new ByteArrayInputStream(new byte[0]));
        RenderableImpl renderable = new RenderableImpl();
        renderable.setRenditionService(service);
        renderable.setContentStore(store);

        InputStream rendition = renderable.getRendition(new Entity(JPEG), PNG);

        assertArrayEquals("mock".getBytes(StandardCharsets.UTF_8), rendition.readAllBytes());
    }

    @Test
    @DisplayName("without a rendition service bean, a provider that cannot be created makes the startup fail")
    void failsAtStartupWhenAProviderCannotBeCreated() {

        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean("provider", FailingProvider.class);
            context.registerBean("renderable", RenderableImpl.class);

            assertThrows(BeanCreationException.class, context::refresh);
        }
    }

    @Test
    @DisplayName("the default current() of a rendition service is the service itself")
    void defaultCurrentIsTheServiceItself() {

        RenditionService service = new RenditionServiceImpl();

        assertSame(service, service.current());
        assertEquals(0, service.conversions(JPEG).length);
    }

    /**
     * Entity with a MIME type.
     */
    public static class Entity {

        @MimeType
        public String mimeType;

        Entity(String mimeType) {

            this.mimeType = mimeType;
        }
    }

    /**
     * Provider converting JPEG to PNG.
     */
    public static class JpegToPngProvider implements RenditionProvider {

        @Override
        public String consumes() {

            return JPEG;
        }

        @Override
        public String[] produces() {

            return new String[] {PNG};
        }

        @Override
        public InputStream convert(InputStream fromInputSource, String toMimeType) {

            return new ByteArrayInputStream("provider".getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Provider that cannot be created.
     */
    public static class FailingProvider extends JpegToPngProvider {

        public FailingProvider() {

            throw new IllegalStateException("cannot create provider");
        }
    }

    /**
     * Rendition service that refuses direct calls and serves them only from its snapshot.
     */
    public static class SnapshotRenditionService implements RenditionService {

        private final RenditionService snapshot = new RenditionService() {

            @Override
            public boolean canConvert(String fromMimeType, String toMimeType) {

                return true;
            }

            @Override
            public String[] conversions(String fromMimeType) {

                return new String[] {PNG};
            }

            @Override
            public InputStream convert(String fromMimeType, InputStream fromInputSource, String toMimeType) {

                return new ByteArrayInputStream("snapshot".getBytes(StandardCharsets.UTF_8));
            }
        };

        @Override
        public boolean canConvert(String fromMimeType, String toMimeType) {

            return snapshot.canConvert(fromMimeType, toMimeType);
        }

        @Override
        public String[] conversions(String fromMimeType) {

            return snapshot.conversions(fromMimeType);
        }

        @Override
        public InputStream convert(String fromMimeType, InputStream fromInputSource, String toMimeType) {

            throw new AssertionError("convert must be called on current()");
        }

        @Override
        public RenditionService current() {

            return snapshot;
        }
    }
}
