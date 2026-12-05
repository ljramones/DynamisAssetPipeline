package org.dynamisengine.assetpipeline.core.mesh;

import org.dynamisengine.assetpipeline.api.CookProfile;
import org.dynamisengine.assetpipeline.api.mesh.MeshCookRequest;
import org.dynamisengine.assetpipeline.api.mesh.MeshCookResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MeshCookDeterminismTest {

    @Test
    void cookingSameSourceProducesIdenticalBytesAndHash() throws Exception {
        Path source = Files.createTempFile("mesh", ".obj");
        Files.writeString(source, """
                v 0 0 0
                v 1 0 0
                v 0 1 0
                vn 0 0 1
                f 1//1 2//1 3//1
                """);

        Path out1 = Files.createTempDirectory("cook-a");
        Path out2 = Files.createTempDirectory("cook-b");

        MeshCooker cooker = new MeshCooker();

        MeshCookResult result1 = cooker.cook(new MeshCookRequest(
                "mesh/test/triangle",
                source,
                CookProfile.REALTIME_FAST,
                out1
        ));
        MeshCookResult result2 = cooker.cook(new MeshCookRequest(
                "mesh/test/triangle",
                source,
                CookProfile.REALTIME_FAST,
                out2
        ));

        byte[] bytes1 = Files.readAllBytes(result1.cookedFile());
        byte[] bytes2 = Files.readAllBytes(result2.cookedFile());

        assertArrayEquals(bytes1, bytes2);
        assertEquals(result1.digest(), result2.digest());
        assertEquals(org.dynamisengine.content.api.manifest.ContentDigest.sha256(result1.cookedFile()), result1.digest());

        assertEquals("mesh.mgi.v2", result1.typeId());
        assertEquals("triangle.mgi", result1.cookedFile().getFileName().toString());
    }
}
