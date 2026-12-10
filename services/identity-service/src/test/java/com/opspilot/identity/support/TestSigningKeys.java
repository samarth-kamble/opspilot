package com.opspilot.identity.support;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPairGenerator;
import java.util.Base64;

// Ephemeral keys for tests only. Production loads external PEMs and never generates them.
public final class TestSigningKeys {
    public static final Path PRIVATE_KEY;
    public static final Path PUBLIC_KEY;
    static {
        try {
            Path dir = Files.createTempDirectory("opspilot-test-signing-");
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            PRIVATE_KEY = dir.resolve("private.pem");
            PUBLIC_KEY = dir.resolve("public.pem");
            write(PRIVATE_KEY, "PRIVATE KEY", pair.getPrivate().getEncoded());
            write(PUBLIC_KEY, "PUBLIC KEY", pair.getPublic().getEncoded());
            dir.toFile().deleteOnExit();
            PRIVATE_KEY.toFile().deleteOnExit();
            PUBLIC_KEY.toFile().deleteOnExit();
        } catch (Exception failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }
    private static void write(Path path, String label, byte[] der) throws Exception {
        Files.writeString(path, "-----BEGIN " + label + "-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(der)
                + "\n-----END " + label + "-----\n");
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
    }
    private TestSigningKeys() {}
}
