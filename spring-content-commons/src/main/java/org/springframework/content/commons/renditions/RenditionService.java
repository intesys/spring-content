package org.springframework.content.commons.renditions;

import java.io.InputStream;

/**
 * Converts content from one MIME type to another, using the available rendition providers.
 *
 * @author marcobelligoli
 */
public interface RenditionService {

	public boolean canConvert(String fromMimeType, String toMimeType);

	public String[] conversions(String fromMimeType);

	public InputStream convert(String fromMimeType, InputStream fromInputSource,
			String toMimeType);

	/**
	 * Returns a rendition service whose set of providers does not change between two calls.
	 * <p>
	 * Implementations whose providers can be refreshed at runtime return the snapshot in use
	 * at the time of the call, so that a caller can run {@link #canConvert(String, String)}
	 * and {@link #convert(String, InputStream, String)} against the same providers even if a
	 * refresh happens in between. The default implementation returns {@code this}.
	 *
	 * @return a rendition service with a stable set of providers
	 */
	default RenditionService current() {
		return this;
	}

}
