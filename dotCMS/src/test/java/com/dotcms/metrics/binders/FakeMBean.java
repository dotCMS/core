package com.dotcms.metrics.binders;

import java.util.Map;
import javax.management.Attribute;
import javax.management.AttributeList;
import javax.management.AttributeNotFoundException;
import javax.management.DynamicMBean;
import javax.management.MBeanAttributeInfo;
import javax.management.MBeanInfo;

/**
 * A read-only MBean whose attributes are the entries of a map, for standing in for Tomcat and
 * HikariCP MBeans in unit tests. Unlike a standard MBean, it keeps the attribute names exactly as
 * given, so it can expose Tomcat's lower-case names such as {@code requestCount}.
 */
final class FakeMBean implements DynamicMBean {

    private final Map<String, Object> attributes;

    /**
     * Creates the MBean.
     *
     * @param attributes the attribute names and their values
     */
    FakeMBean(final Map<String, Object> attributes) {
        this.attributes = Map.copyOf(attributes);
    }

    /**
     * Returns the value of one attribute.
     *
     * @param name the attribute name
     * @return the value given at construction
     * @throws AttributeNotFoundException if the attribute was not given
     */
    @Override
    public Object getAttribute(final String name) throws AttributeNotFoundException {
        if (!attributes.containsKey(name)) {
            throw new AttributeNotFoundException(name);
        }
        return attributes.get(name);
    }

    /** Attributes are read-only; setting one is not supported. */
    @Override
    public void setAttribute(final Attribute attribute) {
        throw new UnsupportedOperationException("read-only");
    }

    /**
     * Returns the values of the named attributes that exist.
     *
     * @param names the attribute names
     * @return the values found
     */
    @Override
    public AttributeList getAttributes(final String[] names) {
        final AttributeList list = new AttributeList();
        for (final String name : names) {
            if (attributes.containsKey(name)) {
                list.add(new Attribute(name, attributes.get(name)));
            }
        }
        return list;
    }

    /** Attributes are read-only; setting them is not supported. */
    @Override
    public AttributeList setAttributes(final AttributeList list) {
        throw new UnsupportedOperationException("read-only");
    }

    /** No operations are exposed. */
    @Override
    public Object invoke(final String action, final Object[] params, final String[] signature) {
        throw new UnsupportedOperationException(action);
    }

    /**
     * Describes the attributes, all read-only.
     *
     * @return the MBean description
     */
    @Override
    public MBeanInfo getMBeanInfo() {
        final MBeanAttributeInfo[] info = attributes.entrySet().stream()
                .map(entry -> new MBeanAttributeInfo(entry.getKey(), entry.getValue().getClass().getName(),
                        entry.getKey(), true, false, false))
                .toArray(MBeanAttributeInfo[]::new);
        return new MBeanInfo(FakeMBean.class.getName(), "test stand-in", info, null, null, null);
    }
}
