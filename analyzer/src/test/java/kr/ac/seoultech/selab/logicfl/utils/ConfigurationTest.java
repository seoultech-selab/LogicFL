package kr.ac.seoultech.selab.logicfl.utils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import logicfl.utils.Configuration;

public class ConfigurationTest {

    @Test
    public void testOneTargetPrefix() {
        assertTrue(Configuration.isTarget("app.DBApp", "app"));
        assertFalse(Configuration.isTarget("util.TypeParser", "app"));
        assertTrue(Configuration.isTarget("util.TypeParser", ""));
    }

    @Test
    public void testSeveralTargetPrefixes() {
        String prefixes = "app, util,";
        assertTrue(Configuration.isTarget("app.DBApp", prefixes));
        assertTrue(Configuration.isTarget("util.validation.Validator", prefixes));
        assertFalse(Configuration.isTarget("java.util.Hashtable", prefixes));
    }
}
