package com.TTT.Context;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextAccessJvmInteropTest {
    @Test
    void javaCannotConstructScopeOrMutateItsAuthority() throws Exception {
        assertTrue(Arrays.stream(ContextAccessScope.class.getConstructors())
                .allMatch(constructor -> constructor.isSynthetic()),
            "Scopes should have no public constructor callable from Java source");

        var first = new ContextResourceSelector.Resource("first");
        var second = new ContextResourceSelector.Resource("second");
        var added = new ContextResourceSelector.Resource("added");
        var supplied = new LinkedHashSet<ContextResourceSelector>();
        supplied.add(first);
        supplied.add(second);
        var rights = new ContextAccessRights(supplied, Set.of(), Set.of(), Set.of(), Set.of(), true);
        var scope = ContextAccess.INSTANCE.issueRootScope(new ExecutionPrincipal("java-host"), rights);

        Method rightsGetter = Arrays.stream(ContextAccessScope.class.getDeclaredMethods())
            .filter(method -> method.getName().startsWith("getRights$"))
            .findFirst()
            .orElse(null);
        assertNotNull(rightsGetter, "Kotlin internal rights accessor should remain available to Kotlin code");
        var scopeRights = (ContextAccessRights) rightsGetter.invoke(scope);
        var exposedSelectors = scopeRights.getReadableResources();

        assertAll(
            () -> assertTrue(rightsGetter.isSynthetic(),
                "The Kotlin-only rights accessor must be hidden from Java source callers"),
            () -> assertThrows(UnsupportedOperationException.class, () -> exposedSelectors.add(added),
                "A JVM caller must not mutate authority through the rights snapshot"),
            () -> assertTrue(!exposedSelectors.contains(added),
                "A failed mutation must not broaden the installed scope")
        );
    }
}
