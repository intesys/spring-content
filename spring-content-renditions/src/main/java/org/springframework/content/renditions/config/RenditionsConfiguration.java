package org.springframework.content.renditions.config;

import internal.org.springframework.content.renditions.loader.AlfrescoTransformCoreRenditionProviderLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.content.renditions.RefreshableRenditionService;
import org.springframework.content.renditions.loader.ExternalRenditionProviderLoader;
import org.springframework.content.renditions.loader.ExternalRenditionProviderLoaderExecutor;
import org.springframework.content.renditions.renderers.PdfToJpegRenderer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.annotation.Order;

/**
 * Configuration of the renditions: the built-in renderers, the external rendition provider
 * loaders and the refreshable {@code renditionService} bean.
 *
 * @author marcobelligoli
 */
@Configuration
@ComponentScan(basePackageClasses = PdfToJpegRenderer.class)
@PropertySource("classpath:renditions.properties")
public class RenditionsConfiguration {

    private static final Logger LOGGER = LoggerFactory.getLogger(RenditionsConfiguration.class);

    @Bean
    @Order(1)
    @ConditionalOnProperty(name = "alfresco.transform.core.url")
    public ExternalRenditionProviderLoader alfrescoTransformCoreRenditionProviderLoader(
        @Value("${alfresco.transform.core.url}") String alfrescoTransformCoreUrl,
        @Value("${spring.content.renditions.loaders.maxRetries}") Integer maxRetries,
        @Value("${spring.content.renditions.loaders.timeoutSeconds}") Integer timeoutSeconds, DefaultListableBeanFactory registry) {

        LOGGER.debug("Registering AlfrescoTransformCoreRenditionProviderLoader...");
        return new AlfrescoTransformCoreRenditionProviderLoader(alfrescoTransformCoreUrl, "AlfrescoTransformCore", maxRetries, timeoutSeconds, registry);
    }

    @Bean
    @Order(2)
    public ExternalRenditionProviderLoaderExecutor externalRenditionProviderLoaderExecutor(
        @Value("${spring.content.renditions.loaders.active}") Boolean renditionsLoaderActive,
        ObjectProvider<RefreshableRenditionService> renditionService, ExternalRenditionProviderLoader... loaders) {

        LOGGER.debug("Registering ExternalRenditionProviderLoaderExecutor...");
        return new ExternalRenditionProviderLoaderExecutor(renditionsLoaderActive, renditionService, loaders);
    }

    // created after the executor, so that the initial snapshot includes the providers loaded at startup
    @Bean
    @DependsOn("externalRenditionProviderLoaderExecutor")
    public RefreshableRenditionService renditionService(ListableBeanFactory beanFactory, ObjectProvider<ExternalRenditionProviderLoader> loaders) {

        return new RefreshableRenditionService(beanFactory, loaders.orderedStream().toList());
    }
}
