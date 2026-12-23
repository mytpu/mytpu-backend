package org.mytpu.gateway.integrations.docs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DocsPropertiesTest {

    @Test
    void defaultsGiveFiveHitsWithLongEnoughExcerpt() {
        DocsProperties properties = new DocsProperties(null, null, null, null, null, null);

        assertEquals(5, properties.defaultLimit());
        assertEquals(300, properties.summaryExcerpt());
        assertEquals(2000, properties.dataExcerpt());
    }
}
