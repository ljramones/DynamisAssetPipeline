package org.dynamisengine.assetpipeline.core.mesh;

import org.dynamisengine.assetpipeline.api.CookProfile;
import org.dynamisengine.assetpipeline.api.mesh.MeshCookRequest;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.mgi.MgiPackedMeshCodec;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

class IncrementalCookTest {
    private static final FileTime MARKER = FileTime.fromMillis(1_000_000);
    private static final String TRIANGLE = "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n";
    @TempDir Path directory;

    @Test
    void directPackMatchesCookAndUnchangedInputsSkipAcrossInstances() throws Exception {
        Path source = Files.writeString(directory.resolve("triangle.obj"), TRIANGLE);
        var request = request(source, CookProfile.REALTIME_FULL);
        var spec = Packers.realtimeWithMeshlets();
        var prepared = Pipelines.realtime(MeshLoaders.defaults().load(source));
        var direct = MeshPacker.pack(prepared, spec);
        var cooked = new MeshCooker().cook(request, spec);
        byte[] bytes = Files.readAllBytes(cooked.cookedFile());
        assertArrayEquals(MgiPackedMeshCodec.write(direct, prepared.boundsOrNull().aabb()), bytes);
        var reloaded = MgiPackedMeshCodec.read(bytes).mesh();
        assertEquals(direct.vertexBuffer(), reloaded.vertexBuffer());
        assertEquals(direct.indexBytes(), reloaded.indexBytes());
        assertEquals(direct.meshletDescriptorBufferOrNull(), reloaded.meshletDescriptorBufferOrNull());
        Files.setLastModifiedTime(cooked.cookedFile(), MARKER);
        assertEquals(cooked, new MeshCooker().cook(request, spec));
        assertEquals(MARKER, Files.getLastModifiedTime(cooked.cookedFile()));
    }

    @Test
    void sourceSizeTimestampPipelinePackSpecAndCorruptionInvalidate() throws Exception {
        Path source = Files.writeString(directory.resolve("triangle.obj"), TRIANGLE);
        var fast = request(source, CookProfile.REALTIME_FAST);
        var full = request(source, CookProfile.REALTIME_FULL);
        var cooker = new MeshCooker();
        var cooked = cooker.cook(fast);
        Path output = cooked.cookedFile();
        var originalTime = Files.getLastModifiedTime(source);
        Files.setLastModifiedTime(output, MARKER);
        Files.writeString(source, TRIANGLE + "# changed length\n");
        Files.setLastModifiedTime(source, originalTime);
        cooker.cook(fast);
        assertNotEquals(MARKER, Files.getLastModifiedTime(output));
        Files.setLastModifiedTime(output, MARKER);
        Files.setLastModifiedTime(source, MARKER);
        cooker.cook(fast);
        assertNotEquals(MARKER, Files.getLastModifiedTime(output));
        Files.setLastModifiedTime(output, MARKER);
        cooker.cook(full, Packers.realtimeFast());
        assertNotEquals(MARKER, Files.getLastModifiedTime(output));
        var alternate = cooker.cook(full, Packers.debug());
        byte[] expected = Files.readAllBytes(output);
        assertNotEquals(cooked.contentHash64(), alternate.contentHash64());
        Files.write(output, new byte[]{0});
        assertEquals(alternate, cooker.cook(full, Packers.debug()));
        assertArrayEquals(expected, Files.readAllBytes(output));
        Path stamp = output.resolveSibling(output.getFileName() + ".stamp");
        for (String key : new String[]{"bake", "pipeline", "packing", "registry"}) {
            var values = new Properties();
            try (var in = Files.newInputStream(stamp)) { values.load(in); }
            values.setProperty(key, "obsolete");
            try (var out = Files.newOutputStream(stamp)) { values.store(out, null); }
            Files.setLastModifiedTime(output, MARKER);
            assertEquals(alternate, cooker.cook(full, Packers.debug()));
            assertNotEquals(MARKER, Files.getLastModifiedTime(output), key);
        }
    }

    @Test
    void externalBinChangesAndDeletionInvalidateWithoutTouchingGltf() throws Exception {
        Path source = Files.writeString(directory.resolve("triangle.gltf"), """
            {"asset":{"version":"2.0"},"buffers":[{"uri":"mesh.bin","byteLength":36}],
             "bufferViews":[{"buffer":0,"byteLength":36}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}
            """);
        Path bin = directory.resolve("mesh.bin");
        var data = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN);
        data.asFloatBuffer().put(new float[]{0,0,0, 1,0,0, 0,1,0});
        Files.write(bin, data.array());
        var sourceTime = Files.getLastModifiedTime(source);
        var request = request(source, CookProfile.REALTIME_FULL);
        var cooker = new MeshCooker();
        var first = cooker.cook(request);
        Files.setLastModifiedTime(first.cookedFile(), MARKER);
        assertEquals(first, cooker.cook(request));
        assertEquals(MARKER, Files.getLastModifiedTime(first.cookedFile()));
        data.putFloat(12, 2);
        Files.write(bin, data.array());
        Files.setLastModifiedTime(bin, MARKER);
        var second = cooker.cook(request);
        assertNotEquals(first.contentHash64(), second.contentHash64());
        assertEquals(sourceTime, Files.getLastModifiedTime(source));
        Files.delete(bin);
        assertThrows(IOException.class, () -> cooker.cook(request));
    }

    private MeshCookRequest request(Path source, CookProfile profile) {
        return new MeshCookRequest("mesh/triangle", source, profile, directory.resolve("cooked"));
    }
}
