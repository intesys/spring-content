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

import internal.org.springframework.content.commons.renditions.RenditionServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.DependencyDescriptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.content.commons.renditions.RenditionProvider;
import org.springframework.content.commons.renditions.RenditionService;
import org.springframework.content.renditions.loader.ExternalRenditionProviderLoader;
import org.springframework.core.MethodParameter;
import org.springframework.core.OrderComparator;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.util.Assert;
import org.springframework.util.ClassUtils;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * A {@link RenditionService} whose {@link RenditionProvider}s can change at runtime, for example
 * when an {@link ExternalRenditionProviderLoader} registers or removes provider beans after the
 * application has started.
 * </p>
 * <p>
 * The service holds an immutable snapshot of the providers. Every call reads the snapshot once,
 * so a call never sees a partial refresh. {@link #refresh()} resolves all {@code RenditionProvider}
 * beans in the calling thread and publishes the new snapshot with a single volatile write: the
 * threads that ask for a conversion never look up or create beans.
 * </p>
 * <p>
 * The providers are matched in a deterministic order, which does not change across refreshes:
 * </p>
 * <ol>
 * <li>providers that no loader claims (statically declared beans), by {@code @Order} /
 * {@code Ordered}, on the provider class or on its {@code @Bean} method, then in registration
 * order;</li>
 * <li>providers registered by the loaders, by loader order, then by bean name (see
 * {@link ExternalRenditionProviderLoader#ownsRenditionProvider(String)}).</li>
 * </ol>
 * <p>
 * The providers are the {@code RenditionProvider} beans that could be injected into a
 * {@code RenditionProvider...} parameter: the beans of the parent bean factories are included,
 * and the definitions that are not autowire candidates are left out.
 * </p>
 * <p>
 * A provider that cannot be created during a refresh is logged and left out; the other providers
 * remain usable. When the service is created, a statically declared provider that cannot be
 * created makes the creation fail, as before.
 * </p>
 * <p>
 * {@link #canConvert(String, String)} and {@link #convert(String, InputStream, String)} are two
 * separate calls: a refresh can run in between. Callers that need both calls to see the same
 * providers run them on {@link #current()}.
 * </p>
 *
 * @author marcobelligoli
 */
public class RefreshableRenditionService implements RenditionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RefreshableRenditionService.class);

    /**
     * The varargs parameter the providers were injected into before this service existed: the
     * candidate beans are filtered as for that injection point.
     */
    private static final DependencyDescriptor PROVIDERS_INJECTION_POINT = new DependencyDescriptor(
        new MethodParameter(ClassUtils.getConstructorIfAvailable(RenditionServiceImpl.class, RenditionProvider[].class), 0), false);

    private final ListableBeanFactory beanFactory;
    private final List<ExternalRenditionProviderLoader> loaders;
    private volatile Snapshot snapshot;

    /**
     * Creates the service and resolves the initial set of providers.
     *
     * @param beanFactory the bean factory the {@code RenditionProvider} beans are looked up in
     * @param loaders     the loaders that register provider beans, in loader order
     */
    public RefreshableRenditionService(ListableBeanFactory beanFactory, List<? extends ExternalRenditionProviderLoader> loaders) {

        Assert.notNull(beanFactory, "beanFactory must not be null");
        Assert.notNull(loaders, "loaders must not be null");
        this.beanFactory = beanFactory;
        this.loaders = List.copyOf(loaders);
        this.snapshot = buildSnapshot(true);
    }

    /**
     * Resolves the {@code RenditionProvider} beans again and replaces the providers in use.
     * <p>
     * Calls already running keep using the previous providers; calls started after the refresh
     * use the new ones.
     * </p>
     */
    public synchronized void refresh() {

        this.snapshot = buildSnapshot(false);
    }

    /**
     * Returns the providers in use, as a rendition service that never changes.
     *
     * @return the current snapshot of the providers
     */
    @Override
    public RenditionService current() {

        return snapshot.service();
    }

    /**
     * Returns the bean names of the providers in use, in matching order.
     *
     * @return an immutable list of bean names
     */
    public List<String> getRenditionProviderNames() {

        return snapshot.providerNames();
    }

    @Override
    public boolean canConvert(String fromMimeType, String toMimeType) {

        return snapshot.service().canConvert(fromMimeType, toMimeType);
    }

    @Override
    public String[] conversions(String fromMimeType) {

        return snapshot.service().conversions(fromMimeType);
    }

    @Override
    public InputStream convert(String fromMimeType, InputStream fromInputSource, String toMimeType) {

        return snapshot.service().convert(fromMimeType, fromInputSource, toMimeType);
    }

    private Snapshot buildSnapshot(boolean initial) {

        List<String> staticNames = new ArrayList<>();
        List<List<String>> namesByLoader = new ArrayList<>();
        loaders.forEach(loader -> namesByLoader.add(new ArrayList<>()));

        // the names come in registration order, the ones of this bean factory before the ones of its parents
        for (String name : BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beanFactory, RenditionProvider.class)) {
            if (!isAutowireCandidate(name)) {
                continue;
            }
            int owner = ownerOf(name);
            if (owner < 0) {
                staticNames.add(name);
            }
            else {
                namesByLoader.get(owner).add(name);
            }
        }

        List<NamedProvider> resolved = new ArrayList<>();
        List<NamedProvider> staticProviders = resolve(staticNames, initial);
        // stable sort: providers without an order keep the registration order
        staticProviders.sort(orderComparator(staticProviders));
        resolved.addAll(staticProviders);
        for (List<String> names : namesByLoader) {
            Collections.sort(names);
            resolved.addAll(resolve(names, false));
        }

        List<String> resolvedNames = resolved.stream().map(NamedProvider::name).toList();
        LOGGER.debug("Rendition providers in use: {}", resolvedNames);
        RenditionProvider[] providers = resolved.stream().map(NamedProvider::provider).toArray(RenditionProvider[]::new);
        return new Snapshot(new RenditionServiceImpl(providers), resolvedNames);
    }

    private List<NamedProvider> resolve(List<String> names, boolean failFast) {

        List<NamedProvider> resolved = new ArrayList<>();
        for (String name : names) {
            try {
                resolved.add(new NamedProvider(name, beanFactory.getBean(name, RenditionProvider.class)));
            }
            catch (NoSuchBeanDefinitionException ex) {
                // removed by a loader after the names were read: it is no longer a provider
                LOGGER.debug("Rendition provider {} was removed during the refresh, skipping it", name);
            }
            catch (RuntimeException ex) {
                if (failFast) {
                    throw ex;
                }
                LOGGER.error("Cannot create rendition provider {}, leaving it out", name, ex);
            }
        }
        return resolved;
    }

    private boolean isAutowireCandidate(String name) {

        if (!(beanFactory instanceof ConfigurableListableBeanFactory factory)) {
            return true;
        }
        try {
            return factory.isAutowireCandidate(name, PROVIDERS_INJECTION_POINT);
        }
        catch (NoSuchBeanDefinitionException ex) {
            // removed by a loader after the names were read: resolve() leaves it out
            return true;
        }
    }

    /**
     * Orders the providers as Spring orders the beans injected into a {@code RenditionProvider...}
     * parameter: {@code @Order} on the {@code @Bean} method or on the bean class wins over the
     * order of the instance.
     */
    private Comparator<NamedProvider> orderComparator(List<NamedProvider> providers) {

        OrderComparator comparator = beanFactory instanceof DefaultListableBeanFactory factory
                                     && factory.getDependencyComparator() instanceof OrderComparator dependencyComparator
                                     ? dependencyComparator : AnnotationAwareOrderComparator.INSTANCE;
        Map<Object, String> names = new IdentityHashMap<>();
        providers.forEach(provider -> names.put(provider.provider(), provider.name()));
        return Comparator.comparing(NamedProvider::provider, comparator.withSourceProvider(provider -> orderSource(names.get(provider), provider)));
    }

    private Object orderSource(String name, Object provider) {

        if (name == null || !(beanFactory instanceof ConfigurableListableBeanFactory factory)) {
            return null;
        }
        try {
            BeanDefinition definition = factory.getMergedBeanDefinition(name);
            if (!(definition instanceof RootBeanDefinition rootDefinition)) {
                return null;
            }
            List<Object> sources = new ArrayList<>(2);
            Method factoryMethod = rootDefinition.getResolvedFactoryMethod();
            if (factoryMethod != null) {
                sources.add(factoryMethod);
            }
            Class<?> targetType = rootDefinition.getTargetType();
            if (targetType != null && targetType != provider.getClass()) {
                sources.add(targetType);
            }
            return sources.toArray();
        }
        catch (NoSuchBeanDefinitionException ex) {
            // a singleton registered without a definition: only the instance has an order
            return null;
        }
    }

    private int ownerOf(String beanName) {

        for (int i = 0; i < loaders.size(); i++) {
            if (loaders.get(i).ownsRenditionProvider(beanName)) {
                return i;
            }
        }
        return -1;
    }

    private record Snapshot(RenditionService service, List<String> providerNames) {

    }

    private record NamedProvider(String name, RenditionProvider provider) {

    }
}
