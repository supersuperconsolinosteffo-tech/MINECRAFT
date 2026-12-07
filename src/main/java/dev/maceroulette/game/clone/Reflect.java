package dev.maceroulette.game.clone;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/** Small, defensive reflection helper used by the packet based clone renderer. */
final class Reflect {

    private Reflect() {
    }

    static Class<?> cls(String... names) {
        for (String name : names) {
            try {
                return Class.forName(name);
            } catch (ClassNotFoundException ignored) {
                // try next candidate
            }
        }
        return null;
    }

    static Object field(Object target, String name) {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                // continue
            } catch (IllegalAccessException ex) {
                return null;
            }
        }
        return null;
    }

    /**
     * Reads a static field by name, including {@code private}/{@code protected} ones and fields
     * declared on a superclass. Minecraft's metadata accessors are protected rather than public, so
     * {@link #staticField(Class, String)} (which only sees public fields) cannot find them.
     */
    static Object staticFieldAny(Class<?> owner, String name) {
        if (owner == null) {
            return null;
        }
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(null);
            } catch (NoSuchFieldException ignored) {
                // keep walking up
            } catch (ReflectiveOperationException | RuntimeException ex) {
                return null;
            }
        }
        return null;
    }

    /** True when {@code owner} declares (or inherits) a field with that name. */
    static boolean hasStaticField(Class<?> owner, String name) {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            try {
                c.getDeclaredField(name);
                return true;
            } catch (NoSuchFieldException ignored) {
                // keep walking up
            }
        }
        return false;
    }

    static Object staticField(Class<?> owner, String name) {
        try {
            Field field = owner.getField(name);
            return field.get(null);
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    /** Invokes a static method on {@code owner} (reflection helper for NMS factories). */
    static Object staticCall(Class<?> owner, String method, Object... args) {
        if (owner == null) {
            return null;
        }
        Method found = find(owner, method, args);
        if (found == null) {
            return null;
        }
        try {
            found.setAccessible(true);
            return found.invoke(null, args);
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    static Object call(Object target, String method, Object... args) {
        Method found = find(target.getClass(), method, args);
        if (found == null) {
            return null;
        }
        try {
            found.setAccessible(true);
            return found.invoke(target, args);
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    static Method find(Class<?> owner, String method, Object... args) {
        for (Method candidate : owner.getMethods()) {
            if (!candidate.getName().equals(method) || candidate.getParameterCount() != args.length) {
                continue;
            }
            Class<?>[] params = candidate.getParameterTypes();
            boolean ok = true;
            for (int i = 0; i < params.length; i++) {
                if (!accepts(params[i], args[i])) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                return candidate;
            }
        }
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            for (Method candidate : c.getDeclaredMethods()) {
                if (!candidate.getName().equals(method) || candidate.getParameterCount() != args.length) {
                    continue;
                }
                Class<?>[] params = candidate.getParameterTypes();
                boolean ok = true;
                for (int i = 0; i < params.length; i++) {
                    if (!accepts(params[i], args[i])) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static boolean accepts(Class<?> param, Object arg) {
        if (arg == null) {
            return !param.isPrimitive();
        }
        Class<?> boxed = box(param);
        return boxed.isAssignableFrom(arg.getClass());
    }

    private static Class<?> box(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        if (type == int.class) return Integer.class;
        if (type == double.class) return Double.class;
        if (type == float.class) return Float.class;
        if (type == long.class) return Long.class;
        if (type == boolean.class) return Boolean.class;
        if (type == short.class) return Short.class;
        if (type == byte.class) return Byte.class;
        if (type == char.class) return Character.class;
        return type;
    }

    /** Builds an instance of a record by filling its components through the supplied filler. */
    static Object newRecord(Class<?> recordClass, BiFunction<String, Class<?>, Object> filler) {
        if (!recordClass.isRecord()) {
            return null;
        }
        RecordComponent[] components = recordClass.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            values[i] = filler.apply(components[i].getName(), types[i]);
        }
        try {
            Constructor<?> ctor = recordClass.getDeclaredConstructor(types);
            ctor.setAccessible(true);
            return ctor.newInstance(values);
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    static List<Object> enumSetOf(Class<?> enumClass, String... names) {
        List<Object> constants = new ArrayList<>();
        for (String name : names) {
            for (Object constant : enumClass.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(name)) {
                    constants.add(constant);
                    break;
                }
            }
        }
        return constants;
    }

    static java.util.EnumSet<?> enumSet(Class<?> enumClass, String... names) {
        java.util.EnumSet set = java.util.EnumSet.noneOf((Class<? extends Enum>) enumClass.asSubclass(Enum.class));
        for (Object constant : enumSetOf(enumClass, names)) {
            set.add(constant);
        }
        return set;
    }

    static Object newInstance(Class<?> type, Object... args) {
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            Class<?>[] params = ctor.getParameterTypes();
            if (params.length != args.length) {
                continue;
            }
            boolean ok = true;
            for (int i = 0; i < params.length; i++) {
                if (!accepts(params[i], args[i])) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                continue;
            }
            try {
                ctor.setAccessible(true);
                return ctor.newInstance(args);
            } catch (ReflectiveOperationException ignored) {
                // try the next candidate
            }
        }
        return null;
    }

    static boolean isStatic(Method method) {
        return Modifier.isStatic(method.getModifiers());
    }
}
