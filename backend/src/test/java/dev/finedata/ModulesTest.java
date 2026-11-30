package dev.finedata;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModulesTest {
    @Test void moduleBoundaries() {
        ApplicationModules.of(FineData.class).verify();
    }
}
