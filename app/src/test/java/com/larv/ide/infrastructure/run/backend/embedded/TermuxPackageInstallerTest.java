package com.larv.ide.infrastructure.run.backend.embedded;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Map;

public class TermuxPackageInstallerTest {

    private static final String INDEX =
        "Package: openjdk-17\n"
            + "Version: 17.0.14\n"
            + "Depends: libc++ (>= 1.0), libandroid-support | libandroid-support-static\n"
            + "Filename: pool/main/o/openjdk-17/openjdk-17_17.0.14_aarch64.deb\n"
            + "Size: 12345\n"
            + "\n"
            + "Package: libandroid-support\n"
            + "Version: 1.0\n"
            + "Pre-Depends: libc++\n"
            + "Filename: pool/main/l/libandroid-support/libandroid-support_1.0_aarch64.deb\n"
            + "\n";

    @Test
    public void parseIndexReadsNamesVersionsFilesAndDependencies() {
        Map<String, TermuxPackageInstaller.Pkg> packages =
            TermuxPackageInstaller.parseIndex(INDEX);
        assertEquals(2, packages.size());
        TermuxPackageInstaller.Pkg jdk = packages.get("openjdk-17");
        assertEquals("17.0.14", jdk.version);
        assertEquals("pool/main/o/openjdk-17/openjdk-17_17.0.14_aarch64.deb", jdk.filename);
        assertTrue(jdk.depends.contains("libc++ (>= 1.0)"));
    }

    @Test
    public void parseIndexMergesPreDepends() {
        TermuxPackageInstaller.Pkg lib = TermuxPackageInstaller.parseIndex(INDEX)
            .get("libandroid-support");
        assertTrue(lib.depends.contains("libc++"));
    }

    @Test
    public void stripConstraintKeepsNamesAfterSeparators() {
        assertEquals("libandroid-shmem",
            TermuxPackageInstaller.stripConstraint(" libandroid-shmem"));
        assertEquals("libc++",
            TermuxPackageInstaller.stripConstraint(" libc++ (>= 26)"));
        assertEquals("openjdk-17",
            TermuxPackageInstaller.stripConstraint("openjdk-17"));
        assertEquals("", TermuxPackageInstaller.stripConstraint(""));
    }

    @Test
    public void dependencyPlanIncludesEveryDependency() {
        String index =
            "Package: app\n"
                + "Depends: liba, libb (>= 2), virtual | libc\n"
                + "Filename: pool/app.deb\n\n"
                + "Package: liba\n"
                + "Depends: libc\n"
                + "Filename: pool/liba.deb\n\n"
                + "Package: libb\n"
                + "Filename: pool/libb.deb\n\n"
                + "Package: libc\n"
                + "Filename: pool/libc.deb\n\n";
        Map<String, TermuxPackageInstaller.Pkg> packages =
            TermuxPackageInstaller.parseIndex(index);
        java.util.LinkedHashSet<TermuxPackageInstaller.Pkg> plan =
            new java.util.LinkedHashSet<>();
        TermuxPackageInstaller.collect("app", packages,
            new java.util.HashSet<>(), plan, new java.util.HashSet<>(), null, 0);

        java.util.List<String> names = new java.util.ArrayList<>();
        for (TermuxPackageInstaller.Pkg pkg : plan) names.add(pkg.getName());
        assertTrue("plain dependency planned: " + names, names.contains("liba"));
        assertTrue("versioned dependency planned: " + names, names.contains("libb"));
        assertTrue("alternative dependency planned: " + names, names.contains("libc"));
        assertTrue("requested package planned: " + names, names.contains("app"));
        assertTrue("dependencies come before their dependant",
            names.indexOf("libc") < names.indexOf("app"));
    }
}
