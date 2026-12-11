package internal.org.springframework.content.fragments;

import java.io.InputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.content.commons.fragments.ContentStoreAware;
import org.springframework.content.commons.mappingcontext.ContentProperty;
import org.springframework.content.commons.mappingcontext.MappingContext;
import org.springframework.content.commons.property.PropertyPath;
import org.springframework.content.commons.renditions.Renderable;
import org.springframework.content.commons.renditions.RenditionProvider;
import org.springframework.content.commons.renditions.RenditionService;
import org.springframework.content.commons.repository.ContentStore;
import org.springframework.content.commons.utils.BeanUtils;
import org.springframework.core.io.Resource;

import internal.org.springframework.content.commons.renditions.RenditionServiceImpl;

/**
 * Store fragment that implements {@link Renderable} on top of a {@link RenditionService}.
 * <p>
 * It uses the {@code RenditionService} bean when there is one; otherwise it builds its own
 * service from the {@link RenditionProvider} beans.
 *
 * @author marcobelligoli
 */
public class RenderableImpl implements Renderable, ContentStoreAware, InitializingBean {

    private static final Log LOGGER = LogFactory.getLog(RenderableImpl.class);

    private org.springframework.content.commons.store.ContentStore store;
	private ContentStore<Object, Serializable> contentStore;

    private MappingContext mappingContext;

    private RenditionService renditionService = null;

    private List<RenditionProvider> providers = new ArrayList<>();

    private ObjectProvider<RenditionProvider> providerLookup;

    public RenderableImpl() {
       this.mappingContext = new MappingContext("/", ".");
	}

    public void setRenditionProviders(RenditionProvider... providers) {
        if (providers == null) {
            return;
        }
        for (RenditionProvider provider : providers) {
            this.providers.add(provider);
        }
    }

    /**
     * Provider beans to fall back on when there is no {@link RenditionService} bean.
     * <p>
     * They are looked up once the fragment is configured (see {@link #afterPropertiesSet()})
     * instead of being injected: an injected bean is registered as a dependency, so removing a
     * provider bean definition at runtime would destroy this fragment and, with it, the store
     * that uses it.
     */
    @Autowired(required = false)
    public void setRenditionProviderLookup(ObjectProvider<RenditionProvider> providerLookup) {
        this.providerLookup = providerLookup;
    }

	@Override
	public void setDomainClass(Class<?> domainClass) {
	}

	@Override
	public void setIdClass(Class<?> idClass) {
	}

	@Override
    public void setContentStore(ContentStore store) {
		this.contentStore = store;
	}

    @Override
    public void setContentStore(org.springframework.content.commons.store.ContentStore store) {
        this.store = store;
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

	@Autowired(required = false)
	public void setRenditionService(RenditionService renditionService) {
	    this.renditionService = renditionService;
	}

	/**
	 * Without a {@link RenditionService} bean, builds the fallback service now, so that a provider
	 * that cannot be created makes the startup fail, as when the providers were injected, instead
	 * of every later rendition.
	 */
	@Override
	public void afterPropertiesSet() {
	    getRenditionService();
	}

	// one snapshot for canConvert and convert, so a provider refresh cannot run in between
	private RenditionService currentRenditionService() {
	    RenditionService service = this.getRenditionService();
	    RenditionService current = service.current();
	    // a RenditionService mock does not run the default method and returns null
	    return current != null ? current : service;
	}

	@Override
	public InputStream getRendition(Object entity, String mimeType) {
		String fromMimeType = null;
		fromMimeType = (String) BeanUtils.getFieldWithAnnotation(entity, org.springframework.content.commons.annotations.MimeType.class);
		if (fromMimeType == null) {
			return null;
		}

		RenditionService renditionService = this.currentRenditionService();
		if (renditionService.canConvert(fromMimeType, mimeType)) {
			InputStream content = null;
			try {
                if (store != null) {
                    content = store.getContent(entity);
                } else if (contentStore != null) {
                    content = contentStore.getContent(entity);
                }
				if (content != null) {
					return renditionService.convert(fromMimeType, content, mimeType);
				}
			}
			catch (Exception e) {
				LOGGER.error(String.format("Failed to get rendition from %s to %s", fromMimeType, mimeType), e);
			}
		}
		return null;
	}

    @Override
    public InputStream getRendition(Object entity, PropertyPath propertyPath, String mimeType) {

        Object fromMimeType = null;

        ContentProperty property = this.mappingContext.getContentProperty(entity.getClass(), propertyPath.getName());
        if (property == null) {
            return null;
        }

        fromMimeType = property.getMimeType(entity);

        if (fromMimeType == null) {
            return null;
        }

        RenditionService renditionService = this.currentRenditionService();
        if (renditionService.canConvert(fromMimeType.toString(), mimeType)) {
            try {
                Resource r = null;
                if (store != null) {
                    r = store.getResource(entity, propertyPath);
                } else if (contentStore != null) {
                    r = contentStore.getResource(entity, propertyPath);
                }
                if (r != null) {
                    try (InputStream content = r.getInputStream()) {
                        if (content != null) {
                            return renditionService.convert(fromMimeType.toString(), content, mimeType);
                        }
                    }
                }
            }
            catch (Exception e) {
                LOGGER.error(String.format("Failed to get rendition from %s to %s", fromMimeType, mimeType), e);
            }
        }
        return null;
    }

    @Override
    public boolean hasRendition(Object entity, String mimeType) {

        String fromMimeType = null;
        fromMimeType = (String) BeanUtils.getFieldWithAnnotation(entity, org.springframework.content.commons.annotations.MimeType.class);
        if (fromMimeType == null) {
            return false;
        }

        return this.getRenditionService().canConvert(fromMimeType, mimeType);
    }

    @Override
    public boolean hasRendition(Object entity, PropertyPath propertyPath, String mimeType) {

        ContentProperty property = this.mappingContext.getContentProperty(entity.getClass(), propertyPath.getName());
        // todo: property == null

        Object fromMimeType = null;
        fromMimeType = property.getMimeType(entity);
        if (fromMimeType == null) {
            return false;
        }

        return this.getRenditionService().canConvert(fromMimeType.toString(), mimeType);
    }
}
