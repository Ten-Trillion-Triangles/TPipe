package abi.fixture.probe;

import com.TTT.Util.UtilKt;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;

import java.lang.reflect.Method;
import java.util.List;

/** Test-only C entrypoint for proving configured embedding-prefix reflection in a native image. */
public final class NativeAbiReflectionProbe {

    private NativeAbiReflectionProbe() {
    }

    @CEntryPoint(name = "TPipeAbiTest_customReflectionDeepCopy", publishAs = CEntryPoint.Publish.SymbolOnly)
    public static int customReflectionDeepCopy(IsolateThread thread) {
        try {
            Class<?> fixtureClass = Class.forName("abi.fixture.embedding.EmbeddingReflectionFixture");
            Object source = fixtureClass.getDeclaredConstructor().newInstance();
            Method constructorItemsGetter = fixtureClass.getMethod("getConstructorItems");
            Method bodyItemsGetter = fixtureClass.getMethod("getBodyItems");
            List<?> sourceConstructorItems = (List<?>) constructorItemsGetter.invoke(source);
            List<?> sourceBodyItems = (List<?>) bodyItemsGetter.invoke(source);

            @SuppressWarnings("unchecked")
            List<Object> mutableSourceConstructorItems = (List<Object>) sourceConstructorItems;
            @SuppressWarnings("unchecked")
            List<Object> mutableSourceBodyItems = (List<Object>) sourceBodyItems;
            mutableSourceConstructorItems.add("constructor-before-copy");
            mutableSourceBodyItems.add("body-before-copy");

            Object detached = UtilKt.deepCopyForNativeAbi(source);
            if (detached == source) {
                return 1;
            }

            List<?> detachedConstructorItems = (List<?>) constructorItemsGetter.invoke(detached);
            List<?> detachedBodyItems = (List<?>) bodyItemsGetter.invoke(detached);
            if (sourceConstructorItems == detachedConstructorItems || sourceBodyItems == detachedBodyItems) {
                return 2;
            }
            if (!detachedConstructorItems.equals(sourceConstructorItems) ||
                    !detachedBodyItems.equals(sourceBodyItems)) {
                return 5;
            }

            @SuppressWarnings("unchecked")
            List<Object> mutableConstructorItems = (List<Object>) detachedConstructorItems;
            mutableConstructorItems.add("detached-only");
            @SuppressWarnings("unchecked")
            List<Object> mutableBodyItems = (List<Object>) detachedBodyItems;
            mutableBodyItems.add("detached-only");
            if (sourceConstructorItems.size() != 2 || sourceBodyItems.size() != 2) {
                return 3;
            }

            mutableSourceConstructorItems.add("constructor-after-copy");
            mutableSourceBodyItems.add("body-after-copy");
            if (!detachedConstructorItems.equals(
                    List.of("constructor-source", "constructor-before-copy", "detached-only")) ||
                    !detachedBodyItems.equals(List.of("body-source", "body-before-copy", "detached-only"))) {
                return 6;
            }
            return 0;
        } catch (Throwable ignored) {
            return 4;
        }
    }
}
