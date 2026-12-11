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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.content.renditions.RefreshableRenditionService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * <p>
 * The ExternalRenditionProviderLoaderExecutor class is responsible for managing
 * the initialization and execution of multiple {@link ExternalRenditionProviderLoader}
 * instances. It ensures that the external rendition provider beans are dynamically
 * loaded into the application's context based on the active configuration and
 * provided loaders.
 * </p>
 * <p>
 * The loaders run when the executor is created only if loading is active
 * ({@code spring.content.renditions.loaders.active}). {@link #loadExternalRenditionProviders()}
 * always runs them, then refreshes the {@link RefreshableRenditionService}: it is the supported
 * way for applications to load or refresh the external providers after startup.
 * </p>
 *
 * @author marcobelligoli
 */
public class ExternalRenditionProviderLoaderExecutor {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalRenditionProviderLoaderExecutor.class);

    private final List<ExternalRenditionProviderLoader> loaders = new ArrayList<>();
    private final ObjectProvider<? extends RefreshableRenditionService> renditionService;

    /**
     * Creates an executor that does not refresh any rendition service after loading.
     *
     * @param renditionsLoaderActive whether the loaders run when the executor is created
     * @param loaders                the loaders, in loader order
     */
    @Autowired(required = false)
    public ExternalRenditionProviderLoaderExecutor(Boolean renditionsLoaderActive, ExternalRenditionProviderLoader... loaders) {

        this(renditionsLoaderActive, null, loaders);
    }

    /**
     * Creates an executor that refreshes the given rendition service after each explicit loading.
     *
     * @param renditionsLoaderActive whether the loaders run when the executor is created
     * @param renditionService       the rendition service to refresh, resolved lazily; may be {@code null}
     * @param loaders                the loaders, in loader order
     */
    @Autowired(required = false)
    public ExternalRenditionProviderLoaderExecutor(Boolean renditionsLoaderActive, ObjectProvider<? extends RefreshableRenditionService> renditionService,
        ExternalRenditionProviderLoader... loaders) {

        this.renditionService = renditionService;
        this.loaders.addAll(Arrays.asList(loaders));
        if (Boolean.TRUE.equals(renditionsLoaderActive)) {
            runLoaders();
        }
        else {
            LOGGER.debug("Loading of external rendition providers at startup is disabled");
        }
    }

    /**
     * Runs all the loaders, then refreshes the rendition service so that the providers they
     * registered or removed are used from now on.
     * <p>
     * It always runs the loaders, also when loading at startup is disabled. Calls are serialized.
     * </p>
     */
    public synchronized void loadExternalRenditionProviders() {

        runLoaders();
        RefreshableRenditionService service = renditionService != null ? renditionService.getIfAvailable() : null;
        if (service != null) {
            service.refresh();
        }
        else {
            LOGGER.debug("No refreshable rendition service available, skipping the refresh");
        }
    }

    private void runLoaders() {

        for (var loader : loaders) {
            try {
                LOGGER.debug("Loading beans for loader {}...", loader.getLoaderName());
                loader.loadBeans();
            }
            catch (Exception ex) {
                LOGGER.warn("Error loading beans for loader {} -> [{}]", loader.getLoaderName(), ex.getMessage(), ex);
            }
        }
    }
}
