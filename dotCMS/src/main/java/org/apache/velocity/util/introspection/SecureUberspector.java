package org.apache.velocity.util.introspection;

/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.    
 */

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

import org.apache.velocity.runtime.RuntimeConstants;
import org.apache.velocity.runtime.RuntimeServices;
import org.apache.velocity.util.RuntimeServicesAware;

import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldVariable;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.featureflag.FeatureFlagName;
import com.dotcms.rendering.velocity.util.TemplateEditableObject;
import com.dotcms.rendering.velocity.viewtools.WorkflowTool;
import com.dotcms.rendering.velocity.viewtools.content.ContentMap;
import com.dotcms.rendering.velocity.viewtools.content.LazyLoaderContentMap;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.Role;
import com.dotmarketing.portlets.contentlet.model.ContentletDependencies;
import com.dotmarketing.portlets.structure.model.ContentletRelationships;
import com.dotmarketing.portlets.structure.model.Relationship;
import com.dotmarketing.portlets.workflows.actionlet.WorkFlowActionlet;
import com.dotmarketing.portlets.workflows.model.WorkflowAction;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClass;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClassParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowHistory;
import com.dotmarketing.portlets.workflows.model.WorkflowProcessor;
import com.dotmarketing.portlets.workflows.model.WorkflowScheme;
import com.dotmarketing.portlets.workflows.model.WorkflowStep;
import com.dotmarketing.portlets.workflows.model.WorkflowTask;
import com.liferay.portal.model.User;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;

/**
 * Use a custom introspector that prevents classloader related method 
 * calls.  Use this introspector for situations in which template 
 * writers are numerous or untrusted.  Specifically, this introspector 
 * prevents creation of arbitrary objects or reflection on objects.
 * 
 * <p>To use this introspector, set the following property:
 * <pre>
 * runtime.introspector.uberspect = org.apache.velocity.util.introspection.SecureUberspector
 * </pre>
 * 
 * @author <a href="mailto:wglass@forio.com">Will Glass-Husain</a>
 * @version $Id: SecureUberspector.java 774412 2009-05-13 15:54:07Z nbubna $
 * @since 1.5
 */
public class SecureUberspector extends UberspectImpl implements RuntimeServicesAware
{
    RuntimeServices runtimeServices;
    
    public SecureUberspector()
    {
        super();
    }

    /**
     *  init - generates the Introspector. As the setup code
     *  makes sure that the log gets set before this is called,
     *  we can initialize the Introspector using the log object.
     */
    public void init()
    {
        String [] badPackages = runtimeServices.getConfiguration()
                        .getStringArray(RuntimeConstants.INTROSPECTOR_RESTRICT_PACKAGES);

        String [] badClasses = runtimeServices.getConfiguration()
                        .getStringArray(RuntimeConstants.INTROSPECTOR_RESTRICT_CLASSES);
        
        introspector = new SecureIntrospectorImpl(badClasses, badPackages);
    }
    
    /**
     * Get an iterator from the given object.  Since the superclass method
     * this secure version checks for execute permission.
     * 
     * @param obj object to iterate over
     * @param i line, column, template info
     * @return Iterator for object
     */
    public Iterator getIterator(Object obj, Info i) throws Exception
    {
        if (obj != null)
        {
            SecureIntrospectorControl sic = (SecureIntrospectorControl)introspector;
            if (sic.checkObjectExecutePermission(obj.getClass(), null))
            {
                return super.getIterator(obj, i);
            }
            else
            {
                Logger.warn(this,"Cannot retrieve iterator from " + obj.getClass() +
                         " due to security restrictions.");
            }
        }
        return null;
    }

    /**
     * Resolves a method call. On content, site, container, template, folder and identifier objects, a call that would
     * change the object is resolved to a method that ignores the call, unless the object is the one
     * {@link TemplateEditableObject} names or {@link FeatureFlagName#FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS} is on.
     * On the same terms, a read method on these objects, or on the content map wrappers templates receive (see
     * {@link #copiesReads(Class)}), that returns a date, map, collection or array, such as a content object's
     * {@code getMap()}, returns a copy of it; see {@link #readOnlyValue(Object, Object)}. A workflow script's
     * {@code $workflow.setContentlet} is ignored on the same terms unless its argument is the object
     * {@link TemplateEditableObject} names, because the actionlets that run after the script edit and save whatever
     * content the {@link WorkflowProcessor} holds. While Velocity that the workflow script did not write runs, such as
     * a field's value, changes to the processor and to the objects it hands out (see {@link #WORKFLOW_TYPES}) are
     * ignored, and the maps and lists read from them are copies; see {@link #mayChange(Object)}.
     *
     * @param obj object the method is called on
     * @param methodName name of the method
     * @param args arguments of the call
     * @param i template, line and column of the call
     * @return the method, or {@code null} if it does not resolve
     */
    @Override
    public VelMethod getMethod(Object obj, String methodName, Object[] args, Info i) throws Exception
    {
        final VelMethod method = super.getMethod(obj, methodName, args, i);
        if (method == null)
        {
            return null;
        }
        if (SecureIntrospectorImpl.isModelMutator(obj.getClass(), methodName))
        {
            return new ReadOnlyModelMethod(method, i, (target, params) -> target);
        }
        if (isWorkflowContentSetter(obj, methodName))
        {
            return new ReadOnlyModelMethod(method, i, (target, params) -> params.length > 0 ? params[0] : null);
        }
        if (isTypeChange(obj, methodName))
        {
            return new ReadOnlyModelMethod(method, i, (target, params) -> target);
        }
        if (isWorkflowStateChange(obj, methodName))
        {
            return new ReadOnlyModelMethod(method, i, (target, params) -> target);
        }
        if (copiesReads(obj.getClass()))
        {
            return new ModelReadMethod(method);
        }
        return method;
    }

    /**
     * Resolves a property read. On the model types and the content map wrappers the value read is copied on the same
     * terms as the result of a read method; see {@link #getMethod(Object, String, Object[], Info)}.
     *
     * @param obj object the property is read from
     * @param identifier property name
     * @param i template, line and column of the read
     * @return the property reader, or {@code null} if it does not resolve
     */
    @Override
    public VelPropertyGet getPropertyGet(Object obj, String identifier, Info i) throws Exception
    {
        final VelPropertyGet getter = super.getPropertyGet(obj, identifier, i);
        if (getter != null && copiesReads(obj.getClass()))
        {
            return new ModelReadGetter(getter);
        }
        return getter;
    }

    /**
     * Tells whether a call replaces the content a {@link WorkflowProcessor} holds. {@code setContentlet} is the only
     * way to do that from a template: the processor has no other setter or overload for its content, its content
     * field is not public, and the context maps it hands out do not hold the content.
     *
     * @param obj        the object the call is made on
     * @param methodName the method the call resolves to
     * @return {@code true} for {@code setContentlet} on a workflow processor
     */
    private static boolean isWorkflowContentSetter(final Object obj, final String methodName)
    {
        return obj instanceof WorkflowProcessor && "setContentlet".equals(methodName);
    }

    /**
     * Tells whether a call changes a content type or a field. The content type cache holds one instance of each
     * content type for every caller, so a template that changes one changes what every later request reads. The
     * methods that hand the instance something to keep are {@code constructWithFields} on a content type (it hands the
     * type the fields it would otherwise load) and {@code constructFieldVariables} on a field (a field that nothing
     * has read the variables of yet keeps the first list it is given); only the content type and field factories call
     * them. {@code setOwner} on a content type is not listed because it always throws, as the type is immutable. The
     * reads on these objects are left alone, and the dates, lists and maps they return are copies; see
     * {@link #copiesReads(Class)}.
     *
     * @param obj        the object the call is made on
     * @param methodName the method the call resolves to
     * @return {@code true} for a call that changes a content type or a field
     */
    private static boolean isTypeChange(final Object obj, final String methodName)
    {
        return (obj instanceof ContentType && "constructWithFields".equals(methodName))
                || (obj instanceof Field && "constructFieldVariables".equals(methodName));
    }

    /**
     * The {@link WorkflowProcessor} and the classes of the objects it hands to templates that can be changed: the
     * dependencies the action was fired with (with their relationships, the relationship definitions those name, and
     * the permissions), which the actionlets that save the content use; the user, roles, action, action classes and
     * their parameters (the maps read from the action classes hold the same parameter objects), steps, scheme, task
     * and history entries, which the later actionlets act on and which the caches share with other requests; the
     * actionlets the action classes hand out, which can run and whose parameter lists several actionlet classes share
     * between all their instances; and the {@link WorkflowTool}, whose methods can run an action. The content the
     * processor holds is a model type, and so are the categories the dependencies list. The content types a
     * relationship names, and their fields, can only be changed by the two methods
     * {@link #isTypeChange(Object, String)} names, and their dates and lists are read as copies. Strings, numbers, booleans, enums and locales cannot be changed.
     */
    private static final List<Class<?>> WORKFLOW_TYPES = List.of(WorkflowProcessor.class,
            ContentletDependencies.class, ContentletRelationships.class,
            ContentletRelationships.ContentletRelationshipRecords.class, Relationship.class, Permission.class,
            User.class, Role.class, WorkflowAction.class, WorkflowActionClass.class, WorkflowActionClassParameter.class,
            WorkFlowActionlet.class,
            WorkflowStep.class, WorkflowScheme.class, WorkflowTask.class, WorkflowHistory.class, WorkflowTool.class);

    /**
     * Methods on the {@link #WORKFLOW_TYPES} that change something although their name does not start with
     * {@code set}: {@code abortProcessor} stops the actionlets that follow, {@code reorderRecords} sorts a
     * relationship's records in place, {@code protect} clears a user's sensitive values,
     * {@code executePreAction} and {@code executeAction} run an actionlet, {@code preBatchAction} and
     * {@code executeBatchAction} run the batch steps of an actionlet that runs in a batch (such as Push Publish), and
     * {@code checkout} checks content out for the Save Content actionlet. {@code fire},
     * {@code fireWorkflowPreCheckin}, {@code fireWorkflowPostCheckin} and {@code fireWorkflowNoCheckin} are the
     * {@link WorkflowTool} methods that run a workflow action (its other methods look workflow objects up).
     */
    private static final Set<String> WORKFLOW_CHANGES = Set.of("abortProcessor", "reorderRecords", "protect",
            "executePreAction", "executeAction", "preBatchAction", "executeBatchAction", "checkout", "fire",
            "fireWorkflowPreCheckin", "fireWorkflowPostCheckin", "fireWorkflowNoCheckin");

    /**
     * Tells whether the class is one of the {@link #WORKFLOW_TYPES} or a subclass of one.
     *
     * @param clazz the class of the object a template calls a method on or reads from
     * @return {@code true} for the workflow processor and the objects it hands out
     */
    private static boolean isWorkflowType(final Class<?> clazz)
    {
        return WORKFLOW_TYPES.stream().anyMatch(type -> type.isAssignableFrom(clazz));
    }

    /**
     * Tells whether a call changes the workflow processor or an object it hands out: a setter, such as
     * {@code setContentletDependencies}, {@code setNextStep}, {@code setPermission} or {@code setClazz}, or one of the
     * {@link #WORKFLOW_CHANGES}. The processor's {@code setContentlet} has its own check; see
     * {@link #isWorkflowContentSetter(Object, String)}.
     *
     * @param obj        the object the call is made on
     * @param methodName the method the call resolves to
     * @return {@code true} for a call that changes one of the {@link #WORKFLOW_TYPES}
     */
    private static boolean isWorkflowStateChange(final Object obj, final String methodName)
    {
        return isWorkflowType(obj.getClass())
                && (methodName.startsWith("set") || WORKFLOW_CHANGES.contains(methodName));
    }

    /**
     * Resolves a property assignment ({@code #set($obj.prop = value)}). On the model types it is ignored on the same
     * terms as a changing method call, and so are {@code #set($workflow.contentlet = value)} and the assignment of a
     * property of the workflow processor or an object it hands out; see
     * {@link #getMethod(Object, String, Object[], Info)}.
     *
     * @param obj object the property is assigned on
     * @param identifier property name
     * @param arg value assigned
     * @param i template, line and column of the assignment
     * @return the property writer, or {@code null} if it does not resolve
     */
    @Override
    public VelPropertySet getPropertySet(Object obj, String identifier, Object arg, Info i) throws Exception
    {
        final VelPropertySet setter = super.getPropertySet(obj, identifier, arg, i);
        if (setter == null)
        {
            return null;
        }
        if (SecureIntrospectorImpl.isModelMutator(obj.getClass(), setter.getMethodName()))
        {
            return new ReadOnlyModelSetter(setter, i, (target, value) -> target);
        }
        if (isWorkflowContentSetter(obj, setter.getMethodName()))
        {
            return new ReadOnlyModelSetter(setter, i, (target, value) -> value);
        }
        if (isWorkflowStateChange(obj, setter.getMethodName()))
        {
            return new ReadOnlyModelSetter(setter, i, (target, value) -> target);
        }
        return setter;
    }

    /**
     * Wrappers templates receive in place of a content object, such as {@code $dotContentMap} or what the content
     * tool's {@code find} and {@code load} return. Their reads hand out values the content object holds, so they are
     * copied like reads on the model types.
     */
    private static final List<Class<?>> CONTENT_WRAPPERS = List.of(ContentMap.class, LazyLoaderContentMap.class);

    /**
     * Tells whether what a template reads from an object of this class goes through
     * {@link #readOnlyValue(Object, Object)}: the model types, the {@link #CONTENT_WRAPPERS}, the content types and
     * fields the content type cache hands out (their dates, field lists and variable lists), the field variables those
     * lists hold (their dates are as mutable as the field's own), and the
     * {@link #WORKFLOW_TYPES}, whose lists and maps (the processor's context maps, the dependencies' categories and
     * permissions) the actionlets that run after the current one read.
     *
     * @param clazz the class of the object a template reads from
     * @return {@code true} if values read from it are copied when they could be changed in place
     */
    private static boolean copiesReads(final Class<?> clazz)
    {
        return SecureIntrospectorImpl.isModelType(clazz) || isWorkflowType(clazz)
                || ContentType.class.isAssignableFrom(clazz) || Field.class.isAssignableFrom(clazz)
                || FieldVariable.class.isAssignableFrom(clazz)
                || CONTENT_WRAPPERS.stream().anyMatch(wrapper -> wrapper.isAssignableFrom(clazz));
    }

    /** Class and method pairs already logged, so each refusal is logged once. */
    private static final Set<String> LOGGED_REFUSALS = ConcurrentHashMap.newKeySet();

    /**
     * Tells whether template code may change this object now: the flag is on, or the object is the one the current
     * {@link TemplateEditableObject} scope names. For a content map wrapper, the object checked is the content it
     * wraps, so a workflow action's Velocity still changes its content through {@code $dotContentMap}. The
     * {@link WorkflowProcessor} and the objects it hands out ({@link #WORKFLOW_TYPES}) may be changed unless the
     * innermost scope allows nothing, which is the case while Velocity the workflow script did not write runs (see
     * {@link TemplateEditableObject#isNothingEditable()}); the script itself, and any code outside such a scope, still
     * changes them.
     *
     * @param target the object about to be changed or read from
     * @return {@code true} if the change may go ahead
     */
    private static boolean mayChange(final Object target)
    {
        if (target != null && isWorkflowType(target.getClass()))
        {
            return !TemplateEditableObject.isNothingEditable() || allowsModelMutators();
        }
        return TemplateEditableObject.isEditable(contentOf(target)) || allowsModelMutators();
    }

    /**
     * Returns the content object a content map wrapper stands for, or the object itself for anything else.
     *
     * @param target an object template code reads from or changes
     * @return the wrapped {@link com.dotmarketing.portlets.contentlet.model.Contentlet}, or {@code target}
     */
    private static Object contentOf(final Object target)
    {
        if (target instanceof ContentMap)
        {
            return ((ContentMap) target).getContentObject();
        }
        if (target instanceof LazyLoaderContentMap)
        {
            return ((LazyLoaderContentMap) target).getContentObject();
        }
        return target;
    }

    /**
     * Reads {@link FeatureFlagName#FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS} on every call, so a change made at
     * runtime (in the system table, for instance) applies to the next template call. {@link Config} serves the value
     * from memory, and the flag is read only for a changing call or for a read that returns a value to copy.
     *
     * @return {@code true} if templates may change model objects
     */
    private static boolean allowsModelMutators()
    {
        return Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS, false);
    }

    /**
     * Logs an ignored change once per class and method, with the template that made the first one.
     *
     * @param target the object the template tried to change
     * @param methodName the method that would have changed it
     * @param info where in the template the call is, if known
     */
    private static void logRefusal(final Object target, final String methodName, final Info info)
    {
        final String className = target.getClass().getName();
        if (LOGGED_REFUSALS.add(className + '#' + methodName))
        {
            Logger.warn(SecureUberspector.class, "Template code called " + methodName + " on a " + className
                    + (info != null ? " at " + info : "")
                    + "; the call was ignored because this object is read-only in templates. Set "
                    + FeatureFlagName.FEATURE_FLAG_VELOCITY_ALLOW_MODEL_MUTATORS
                    + "=true to let templates change it. Further calls of this method are not logged.");
        }
    }

    /**
     * A method that changes a model object or a {@link WorkflowProcessor}, or hands a model object to a processor,
     * which runs only when {@link #mayChange(Object)} allows it for the object changed or handed over.
     */
    private static final class ReadOnlyModelMethod implements VelMethod
    {
        private final VelMethod method;
        private final Info info;
        private final BiFunction<Object, Object[], Object> changed;

        /**
         * @param method  the method resolved for the call
         * @param info    where in the template the call is
         * @param changed picks, from the object called and the arguments, the model object the call changes
         */
        ReadOnlyModelMethod(final VelMethod method, final Info info,
                final BiFunction<Object, Object[], Object> changed)
        {
            this.method = method;
            this.info = info;
            this.changed = changed;
        }

        /**
         * Calls the method if the model object it changes may be changed; otherwise logs the call and returns
         * {@code null}.
         *
         * @param o the object
         * @param params the arguments
         * @return the method's result, or {@code null} when the call is ignored
         * @throws Exception as the method throws it
         */
        @Override
        public Object invoke(final Object o, final Object[] params) throws Exception
        {
            if (mayChange(changed.apply(o, params)))
            {
                return method.invoke(o, params);
            }
            logRefusal(o, method.getMethodName(), info);
            return null;
        }

        /** @return whether the wrapped method may be reused */
        @Override
        public boolean isCacheable()
        {
            return method.isCacheable();
        }

        /** @return the wrapped method's name */
        @Override
        public String getMethodName()
        {
            return method.getMethodName();
        }

        /** @return the wrapped method's return type */
        @Override
        public Class getReturnType()
        {
            return method.getReturnType();
        }
    }

    /**
     * A property assignment that changes a model object or a {@link WorkflowProcessor}, or hands a model object to a
     * processor, which runs only when {@link #mayChange(Object)} allows it for the object changed or handed over.
     */
    private static final class ReadOnlyModelSetter implements VelPropertySet
    {
        private final VelPropertySet setter;
        private final Info info;
        private final BiFunction<Object, Object, Object> changed;

        /**
         * @param setter  the setter resolved for the assignment
         * @param info    where in the template the assignment is
         * @param changed picks, from the object assigned on and the value, the model object the assignment changes
         */
        ReadOnlyModelSetter(final VelPropertySet setter, final Info info,
                final BiFunction<Object, Object, Object> changed)
        {
            this.setter = setter;
            this.info = info;
            this.changed = changed;
        }

        /**
         * Assigns the property if the model object it changes may be changed; otherwise logs the assignment and
         * returns {@code null}.
         *
         * @param o the object
         * @param arg the value
         * @return the setter's result, or {@code null} when the assignment is ignored
         * @throws Exception as the setter throws it
         */
        @Override
        public Object invoke(final Object o, final Object arg) throws Exception
        {
            if (mayChange(changed.apply(o, arg)))
            {
                return setter.invoke(o, arg);
            }
            logRefusal(o, setter.getMethodName(), info);
            return null;
        }

        /** @return whether the wrapped setter may be reused */
        @Override
        public boolean isCacheable()
        {
            return setter.isCacheable();
        }

        /** @return the wrapped setter's method name */
        @Override
        public String getMethodName()
        {
            return setter.getMethodName();
        }
    }

    /**
     * Returns what a read method on a model object returned, or a copy of it when the value could be changed in place
     * and the object may not be changed. Dates, time zones (a user's, for instance), maps, collections and arrays are
     * copied, including those nested
     * inside them, so a template cannot reach the object's own values through what it reads; it can still change
     * its copy. Other values are returned as they are: strings, numbers and booleans cannot be changed, and model
     * objects are read-only through this class. A read that returns none of the copied types costs a few type checks;
     * a copied value costs one pass over what it holds.
     *
     * @param target the model object read from
     * @param value  what the read returned
     * @return the value itself, or a copy of it
     */
    private static Object readOnlyValue(final Object target, final Object value)
    {
        if (!isCopied(value) || mayChange(target))
        {
            return value;
        }
        return copyOf(value, new IdentityHashMap<>());
    }

    /**
     * Tells whether {@link #readOnlyValue(Object, Object)} copies a value of this type.
     *
     * @param value a value read from a model object
     * @return {@code true} for a date, time zone, map, collection or array, including an array of a primitive type
     */
    private static boolean isCopied(final Object value)
    {
        return value instanceof Date || value instanceof TimeZone || value instanceof Map
                || value instanceof Collection || (value != null && value.getClass().isArray());
    }

    /**
     * Copies a value and the values nested in it. A container met twice is copied once, so shared and circular
     * references stay shared in the copy rather than being followed without end. The copy keeps the original's class
     * where {@link #cloneOf(Object)} can clone it, so a template can still call that class's own methods, such as a
     * sorted map's {@code firstKey}; other maps and collections become a {@link LinkedHashMap},
     * {@link LinkedHashSet} or {@link ArrayList} holding the elements in the original's order. An array keeps its
     * type unless a copied element is of a class the type cannot hold, in which case it becomes an array of objects.
     *
     * @param value  the value to copy
     * @param copies the containers already copied, by identity
     * @return the copy, or the value itself if it is not of a copied type
     */
    @SuppressWarnings("unchecked")
    private static Object copyOf(final Object value, final Map<Object, Object> copies)
    {
        if (value instanceof Date)
        {
            return ((Date) value).clone();
        }
        if (value instanceof TimeZone)
        {
            return ((TimeZone) value).clone();
        }
        if (!isCopied(value))
        {
            return value;
        }
        final Object copied = copies.get(value);
        if (copied != null)
        {
            return copied;
        }
        final Object clone = cloneOf(value);
        if (value instanceof Map)
        {
            final Map<Object, Object> copy = clone != null ? (Map<Object, Object>) clone
                    : new LinkedHashMap<>((Map<?, ?>) value);
            copies.put(value, copy);
            copy.replaceAll((key, nested) -> copyOf(nested, copies));
            return copy;
        }
        if (value instanceof List)
        {
            final List<Object> copy = clone != null ? (List<Object>) clone : new ArrayList<>((List<?>) value);
            copies.put(value, copy);
            copy.replaceAll(nested -> copyOf(nested, copies));
            return copy;
        }
        if (value instanceof Collection)
        {
            final Collection<Object> copy = clone != null ? (Collection<Object>) clone
                    : value instanceof Set ? new LinkedHashSet<>() : new ArrayList<>();
            copy.clear();
            copies.put(value, copy);
            for (final Object nested : (Collection<?>) value)
            {
                copy.add(copyOf(nested, copies));
            }
            return copy;
        }
        final Class<?> type = value.getClass().getComponentType();
        final int length = Array.getLength(value);
        if (type.isPrimitive())
        {
            final Object copy = Array.newInstance(type, length);
            copies.put(value, copy);
            System.arraycopy(value, 0, copy, 0, length);
            return copy;
        }
        // Copied into an array of objects first, because a copied element may be of a class the array's type cannot
        // hold (a ConcurrentHashMap is copied as a LinkedHashMap)
        final Object[] copy = new Object[length];
        copies.put(value, copy);
        boolean fitsType = true;
        for (int n = 0; n < length; n++)
        {
            copy[n] = copyOf(((Object[]) value)[n], copies);
            fitsType &= copy[n] == null || type.isInstance(copy[n]);
        }
        if (!fitsType || value.getClass() == Object[].class)
        {
            return copy;
        }
        // Recorded again so the next time this array is met it gets the typed copy, not the array of objects
        final Object[] typed = Arrays.copyOf(copy, length, (Class<? extends Object[]>) value.getClass());
        copies.put(value, typed);
        return typed;
    }

    /**
     * Clones a map or collection of a JDK class that has a public {@code clone}, which keeps its class, and for a
     * sorted map or set its comparator. A {@link JSONObject} or {@link JSONArray}, such as what a content map's
     * {@code getFieldVariablesJson} returns, is copied into a new one, so it still renders as JSON text. The clone is
     * shallow: {@link #copyOf(Object, Map)} then copies what it holds.
     *
     * @param value a map or collection
     * @return the clone, or {@code null} if the value is of another class
     */
    private static Object cloneOf(final Object value)
    {
        if (value instanceof JSONObject)
        {
            return new JSONObject((Map<?, ?>) value);
        }
        if (value instanceof JSONArray)
        {
            return new JSONArray((Collection<?>) value);
        }
        if (value instanceof HashMap)
        {
            // Includes subclasses that render their own text, such as the map a key/value field returns
            return ((HashMap<?, ?>) value).clone();
        }
        if (value instanceof TreeMap)
        {
            return ((TreeMap<?, ?>) value).clone();
        }
        if (value instanceof ArrayList)
        {
            // Includes subclasses, for example a tag field's list
            return ((ArrayList<?>) value).clone();
        }
        if (value instanceof LinkedList)
        {
            return ((LinkedList<?>) value).clone();
        }
        if (value instanceof TreeSet)
        {
            return ((TreeSet<?>) value).clone();
        }
        return null;
    }

    /** A read method on a model object, whose result goes through {@link #readOnlyValue(Object, Object)}. */
    private static final class ModelReadMethod implements VelMethod
    {
        private final VelMethod method;

        ModelReadMethod(final VelMethod method)
        {
            this.method = method;
        }

        /**
         * Calls the method and copies the result if it could otherwise be used to change the object.
         *
         * @param o the model object
         * @param params the arguments
         * @return the result or its copy
         * @throws Exception as the method throws it
         */
        @Override
        public Object invoke(final Object o, final Object[] params) throws Exception
        {
            return readOnlyValue(o, method.invoke(o, params));
        }

        /** @return whether the wrapped method may be reused */
        @Override
        public boolean isCacheable()
        {
            return method.isCacheable();
        }

        /** @return the wrapped method's name */
        @Override
        public String getMethodName()
        {
            return method.getMethodName();
        }

        /** @return the wrapped method's return type */
        @Override
        public Class getReturnType()
        {
            return method.getReturnType();
        }
    }

    /** A property read on a model object, whose value goes through {@link #readOnlyValue(Object, Object)}. */
    private static final class ModelReadGetter implements VelPropertyGet
    {
        private final VelPropertyGet getter;

        ModelReadGetter(final VelPropertyGet getter)
        {
            this.getter = getter;
        }

        /**
         * Reads the property and copies the value if it could otherwise be used to change the object.
         *
         * @param o the model object
         * @return the value or its copy
         * @throws Exception as the getter throws it
         */
        @Override
        public Object invoke(final Object o) throws Exception
        {
            return readOnlyValue(o, getter.invoke(o));
        }

        /** @return whether the wrapped getter may be reused */
        @Override
        public boolean isCacheable()
        {
            return getter.isCacheable();
        }

        /** @return the wrapped getter's method name */
        @Override
        public String getMethodName()
        {
            return getter.getMethodName();
        }
    }

    /**
     * Store the RuntimeServices before the object is initialized..
     * @param rs RuntimeServices object for initialization
     */
    public void setRuntimeServices(RuntimeServices rs)
    {
        this.runtimeServices = rs;
    }
    
    
}
