package org.dynamisengine.assetpipeline.core.mesh;

import org.dynamisengine.meshforge.loader.GltfMeshLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Properties;

/** Build provenance kept beside the distributable MGI. External URIs resolve relative to the source. */
final class CookStamp {
    private static final String DEPENDENCY = "external.";
    private static final String DIGEST = "output.sha256";
    private final Path source;
    private final Properties fields = new Properties();

    CookStamp(Path source, int bakeVersion, String registry, String pipeline, long spec) throws IOException {
        this.source = source.toAbsolutePath().normalize();
        fields.setProperty("source.path", this.source.toString());
        fields.setProperty("source.stamp", fileStamp(source));
        fields.setProperty("bake", Integer.toString(bakeVersion));
        fields.setProperty("registry", registry);
        fields.setProperty("pipeline", pipeline);
        fields.setProperty("packing", Long.toUnsignedString(spec));
    }

    /** Returns the verified cooked digest, or null when the output needs a new bake. */
    String reusableDigest(Path stamp, Path cooked) {
        if (!Files.isRegularFile(stamp) || !Files.isRegularFile(cooked)) return null;
        var saved = new Properties();
        try (var input = Files.newInputStream(stamp)) {
            saved.load(input);
            for (var key : fields.stringPropertyNames()) {
                if (!fields.getProperty(key).equals(saved.getProperty(key))) return null;
            }
            long dependencies = saved.stringPropertyNames().stream().filter(k -> k.startsWith(DEPENDENCY)).count();
            if (!Long.toString(dependencies).equals(saved.getProperty("dependencyCount")) || !dependenciesMatch(saved)) return null;
            String expected = saved.getProperty(DIGEST);
            if (expected == null) return null;
            try (var bytes = Files.newInputStream(cooked)) {
                var sha = sha256();
                byte[] buffer = new byte[32 * 1024];
                for (int count; (count = bytes.read(buffer)) >= 0;) sha.update(buffer, 0, count);
                return expected.equals(HexFormat.of().formatHex(sha.digest())) ? expected : null;
            }
        } catch (IOException | IllegalArgumentException invalidStamp) {
            return null;
        }
    }

    void observeExternal(String uri, Path file) throws IOException {
        String value = fileStamp(file);
        Object previous = fields.putIfAbsent(DEPENDENCY + uri, value);
        if (previous != null && !previous.equals(value)) throw new IOException("External buffer changed during cook: " + file);
    }

    void verifyInputs() throws IOException {
        if (!fields.getProperty("source.stamp").equals(fileStamp(source)) || !dependenciesMatch(fields)) {
            throw new IOException("Mesh inputs changed during cook: " + source);
        }
    }

    private boolean dependenciesMatch(Properties props) throws IOException {
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith(DEPENDENCY)) {
                Path file = GltfMeshLoader.resolveExternalBuffer(source, key.substring(DEPENDENCY.length()));
                if (!props.getProperty(key).equals(fileStamp(file))) return false;
            }
        }
        return true;
    }

    void write(Path path, String digest) throws IOException {
        fields.setProperty(DIGEST, digest);
        long count = fields.stringPropertyNames().stream().filter(k -> k.startsWith(DEPENDENCY)).count();
        fields.setProperty("dependencyCount", Long.toString(count));
        try (var out = Files.newOutputStream(path)) {
            fields.store(out, "Mesh cook inputs");
        }
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static String fileStamp(Path file) throws IOException {
        var attrs = Files.readAttributes(file, BasicFileAttributes.class);
        return attrs.size() + "/" + attrs.lastModifiedTime().toInstant();
    }
}
