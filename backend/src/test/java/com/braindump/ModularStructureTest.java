package com.braindump;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

class ModularStructureTest {

    private final ApplicationModules applicationModules = ApplicationModules.of(BraindumpApplication.class);

    @Test
    void modulesOnlyUseEachOtherThroughTheirPublicPackage() {
        applicationModules.verify();
    }

    @Test
    void writeModuleDocumentation() {
        new Documenter(applicationModules).writeDocumentation();
    }
}
