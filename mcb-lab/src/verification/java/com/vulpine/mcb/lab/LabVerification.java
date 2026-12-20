package com.vulpine.mcb.lab;

/** Standalone lab checks executed by Gradle check without a test framework. */
public final class LabVerification {
    public static void main(String[] args) {
        LabWorldTest.main(args);
        LabRuntimeTest.main(args);
        LabKitTest.main(args);
        NaturalMarksTest.main(args);
    }
}
