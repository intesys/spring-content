package internal.org.springframework.content.elasticsearch;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.elasticsearch.client.RestHighLevelClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.content.commons.renditions.RenditionProvider;
import org.springframework.content.commons.renditions.RenditionService;
import org.springframework.content.commons.search.IndexService;
import org.springframework.content.elasticsearch.AttributeProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import internal.org.springframework.content.commons.renditions.RenditionServiceImpl;

/**
 * Configuration of the Elasticsearch full-text index service.
 *
 * @author marcobelligoli
 */
@Configuration
public class ElasticsearchConfig {

    @Autowired
    private RestHighLevelClient client;

    @Autowired(required=false)
    private RenditionService renditionService;

    @Autowired(required = false)
    private AttributeProvider attributeProvider;

    private List<RenditionProvider> providers = new ArrayList<>();

    private ObjectProvider<RenditionProvider> providerLookup;

    public void setRenditionProviders(RenditionProvider... providers) {
        if (providers == null) {
            return;
        }
        for (RenditionProvider provider : providers) {
            this.providers.add(provider);
        }
    }

    // Provider beans to fall back on when there is no RenditionService bean. They are looked up
    // lazily instead of being injected: an injected bean is registered as a dependency, so removing
    // a provider bean definition at runtime would destroy this configuration and the index service.
    @Autowired(required = false)
    public void setRenditionProviderLookup(ObjectProvider<RenditionProvider> providerLookup) {
        this.providerLookup = providerLookup;
    }

    public RenditionService getRenditionService() {
        if (this.renditionService == null) {
            List<RenditionProvider> allProviders = new ArrayList<>(providers);
            if (providerLookup != null) {
                providerLookup.orderedStream().forEach(allProviders::add);
            }
            this.renditionService = new RenditionServiceImpl(allProviders.toArray(new RenditionProvider[0]));
        }
        return this.renditionService;
    }

    @Bean
    public IndexService elasticFulltextIndexService() throws IOException {
        return new ElasticsearchIndexServiceImpl(client, this.getRenditionService(), indexManager(), attributeProvider);
    }

    @Bean
    public IndexManager indexManager() {
        return new IndexManager(client);
    }
}
