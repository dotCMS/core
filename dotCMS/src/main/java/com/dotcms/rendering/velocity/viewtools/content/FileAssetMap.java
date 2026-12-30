package com.dotcms.rendering.velocity.viewtools.content;

import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import org.apache.commons.lang.builder.ToStringBuilder;

public class FileAssetMap extends FileAsset {
    private static final long serialVersionUID = -3798679965316360641L;

    private static final String URL_MASK = "/dA/%s/%s";

    /**
     * Default constructor
     */
    public FileAssetMap() {
    }

    /**
     * copy constructor
     * @param contentlet
     * @throws Exception
     */
    public FileAssetMap(final FileAsset contentlet) throws Exception {
        super(contentlet);
    }

    /**
     * What {@link #toString()} prints when this map stands for the file an image or file field points to: the
     * identifier the field stores. {@code null} otherwise.
     */
    private String storedValue;

    /**
     * Makes this map print the identifier an image or file field stores, as the raw {@link Contentlet} prints that
     * field, so {@code /dA/$content.image} keeps working on content maps. Not public: templates cannot call it.
     *
     * @param storedValue the identifier the field stores
     * @return this map
     */
    FileAssetMap printingStoredValue(final String storedValue) {
        this.storedValue = storedValue;
        return this;
    }

    /**
     * Prints the identifier the image or file field stores when this map was resolved from one, and otherwise a short
     * description of the file: its content type, identifier, inode and title. The description is built from those
     * four values only, so printing or logging a file asset does not walk every property by reflection.
     *
     * @return the stored identifier, or the file's short description
     */
    @Override
    public String toString() {
        if (this.storedValue != null) {
            return this.storedValue;
        }
        return new ToStringBuilder(this)
                .append("contentType", getContentTypeId())
                .append("identifier", getIdentifier())
                .append("inode", getInode())
                .append("title", getTitle())
                .toString();
    }

    public String getUri() throws DotDataException {
        return super.getURI();
    }

    /**
     * Create a new instance of FileAssetMap using a contentlet
     * @param contentlet
     * @return FileAssetMap new instance
     * @throws Exception
     */
    public static FileAssetMap of(final Contentlet contentlet) throws Exception {
        final FileAsset fileAsset = APILocator.getFileAssetAPI().fromContentlet(contentlet);
        return APILocator.getFileAssetAPI().fromFileAsset(fileAsset);
    }

    public String getShortyUrl() {

        if (getFileAsset() != null) {
            String shorty = APILocator.getShortyAPI().shortify(getIdentifier());
            return String.format(URL_MASK, shorty, getFileAsset().getName());
        } else {
            return null;
        }
    }

    public String getShorty() {

        return APILocator.getShortyAPI().shortify(getIdentifier());
    }
    
    public String getShortyUrlInode() {

        if (getFileAsset() != null) {
            String shorty = APILocator.getShortyAPI().shortify(getInode());
            return String.format(URL_MASK, shorty, getFileAsset().getName());
        } else {
            return null;
        }
    }
    
}
