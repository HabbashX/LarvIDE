package com.larv.ide.infrastructure.packages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class JdtlsSetupTest {

    @Test
    public void installCommandDownloadsExtractsAndWritesTheLauncher() {
        String command = JdtlsSetup.installCommand();
        assertTrue(command.startsWith("set -e"));
        assertTrue(command.contains(JdtlsSetup.DOWNLOAD_URL));
        assertTrue(command.contains("tar -xzf"));
        assertTrue(command.contains("chmod +x \"$PREFIX/bin/jdtls\""));
        // The heredoc must be opened and closed exactly once, or the launcher
        // would swallow the rest of the command.
        assertEquals(3, command.split("LARV_JDTLS", -1).length);
    }

    @Test
    public void launcherFindsAJavaRuntimeEvenOutsidePath() {
        String script = JdtlsSetup.launcherScript();
        assertTrue(script.startsWith("#!/usr/bin/env bash"));
        assertTrue(script.contains("lib/jvm/*/bin/java"));
        assertTrue(script.contains("no Java runtime found"));
    }

    @Test
    public void launcherStartsTheEquinoxServerInStdioMode() {
        String script = JdtlsSetup.launcherScript();
        assertTrue(script.contains("org.eclipse.equinox.launcher_*.jar"));
        assertTrue(script.contains("-Dosgi.sharedConfiguration.area=\"$JDTLS_DIR/config_linux\""));
        assertTrue(script.contains("-Dosgi.sharedConfiguration.area.readOnly=true"));
        assertTrue(script.contains("-Dosgi.configuration.cascaded=true"));
        assertTrue(script.contains("-Dosgi.checkConfiguration=true"));
        assertTrue(script.contains("-data \"$DATA\""));
        assertTrue(script.contains("exec \"$JAVA_BIN\""));
        assertTrue(script.contains("--add-modules=ALL-SYSTEM"));
    }

    @Test
    public void packagesIncludeTheJdkAndDownloadTools() {
        assertTrue(JdtlsSetup.PACKAGES.contains("openjdk-21"));
        assertTrue(JdtlsSetup.PACKAGES.contains("curl"));
        assertTrue(JdtlsSetup.PACKAGES.contains("tar"));
    }
}
