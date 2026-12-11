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
package org.springframework.content.renditions.loader;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.content.renditions.RefreshableRenditionService;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ExternalRenditionProviderLoaderExecutor}.
 *
 * @author marcobelligoli
 */
@ExtendWith(MockitoExtension.class)
class ExternalRenditionProviderLoaderExecutorTest {

    @Mock
    private ExternalRenditionProviderLoader loader1;

    @Mock
    private ExternalRenditionProviderLoader loader2;

    @Mock
    private ObjectProvider<RefreshableRenditionService> renditionServiceProvider;

    @Mock
    private RefreshableRenditionService renditionService;

    @Test
    @DisplayName("runs the loaders at creation when loading is active, without refreshing")
    void loadsAtStartupWhenActive() {

        new ExternalRenditionProviderLoaderExecutor(true, renditionServiceProvider, loader1, loader2);

        verify(loader1).loadBeans();
        verify(loader2).loadBeans();
        verify(renditionServiceProvider, never()).getIfAvailable();
    }

    @Test
    @DisplayName("does not run the loaders at creation when loading is not active")
    void doesNotLoadAtStartupWhenInactive() {

        new ExternalRenditionProviderLoaderExecutor(false, renditionServiceProvider, loader1);

        verify(loader1, never()).loadBeans();
    }

    @Test
    @DisplayName("an explicit call loads and then refreshes, also when loading is not active")
    void explicitCallLoadsAndRefreshes() {

        when(renditionServiceProvider.getIfAvailable()).thenReturn(renditionService);
        var executor = new ExternalRenditionProviderLoaderExecutor(false, renditionServiceProvider, loader1, loader2);

        executor.loadExternalRenditionProviders();

        InOrder order = inOrder(loader1, loader2, renditionService);
        order.verify(loader1).loadBeans();
        order.verify(loader2).loadBeans();
        order.verify(renditionService).refresh();
    }

    @Test
    @DisplayName("a failing loader does not stop the other loaders nor the refresh")
    void failingLoaderDoesNotStopTheOthers() {

        when(renditionServiceProvider.getIfAvailable()).thenReturn(renditionService);
        lenient().when(loader1.getLoaderName()).thenReturn("loader1");
        doThrow(new IllegalStateException("service down")).when(loader1).loadBeans();
        var executor = new ExternalRenditionProviderLoaderExecutor(false, renditionServiceProvider, loader1, loader2);

        executor.loadExternalRenditionProviders();

        verify(loader2).loadBeans();
        verify(renditionService).refresh();
    }

    @Test
    @DisplayName("logs the error of a failing loader with its stack trace")
    void logsTheErrorOfAFailingLoader() {

        when(loader1.getLoaderName()).thenReturn("loader1");
        doThrow(new IllegalStateException("service down")).when(loader1).loadBeans();
        var executor = new ExternalRenditionProviderLoaderExecutor(false, loader1);

        Logger logger = (Logger) LoggerFactory.getLogger(ExternalRenditionProviderLoaderExecutor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            executor.loadExternalRenditionProviders();
        }
        finally {
            logger.detachAppender(appender);
        }

        assertTrue(appender.list.stream()
                                .anyMatch(event -> event.getLevel() == Level.WARN
                                                   && event.getFormattedMessage().contains("loader1")
                                                   && event.getThrowableProxy() != null),
                   () -> "Expected a WARN log with the stack trace, got " + appender.list);
    }

    @Test
    @DisplayName("without a rendition service, an explicit call only runs the loaders")
    void loadsWithoutRenditionService() {

        var executor = new ExternalRenditionProviderLoaderExecutor(false, loader1);

        assertDoesNotThrow(executor::loadExternalRenditionProviders);
        verify(loader1).loadBeans();
    }
}
