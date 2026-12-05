package org.dynamisengine.assetpipeline.core.mesh;

import org.dynamisengine.assetpipeline.api.mesh.MeshCookRequest;
import org.dynamisengine.assetpipeline.api.mesh.MeshCookResult;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.loader.MeshLoadOptions;
import org.dynamisengine.meshforge.mgi.MgiPackedMeshCodec;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.dynamisengine.content.api.manifest.ContentDigest;
import java.util.List;
import java.util.Objects;

public final class MeshCooker {
    public static final String TYPE_ID = MgiPackedMeshCodec.TYPE_ID;
    private final MeshLoaders loaders;

    public MeshCooker() {
        this(MeshLoaders.defaults());
    }

    public MeshCooker(MeshLoaders loaders) {
        this.loaders = Objects.requireNonNull(loaders);
    }

    public MeshCookResult cook(MeshCookRequest request) throws IOException {
        return cook(request, switch (request.profile()) {
            case REALTIME_FAST -> Packers.realtimeFast();
            case REALTIME_FULL -> Packers.realtime();
        });
    }

    /** Cooks with a caller-supplied layout, including meshlet-enabled packing. */
    public MeshCookResult cook(MeshCookRequest request, PackSpec spec) throws IOException {
        Path output = request.outputDir().resolve(request.assetId() + ".mgi");
        Path stampFile = output.resolveSibling(output.getFileName() + ".stamp");
        String pipeline = switch (request.profile()) {
            case REALTIME_FAST -> Pipelines.realtimeFastIdentity();
            case REALTIME_FULL -> Pipelines.realtimeIdentity();
        };
        var stamp = new CookStamp(request.sourceFile(), Pipelines.BAKE_VERSION, loaders.cacheIdentity(), pipeline, spec.stableHash());
        ContentDigest digest = stamp.reusableDigest(stampFile, output);
        if (digest == null) {
            var options = MeshLoadOptions.builder().onExternalBuffer(stamp::observeExternal).build();
            var mesh = loaders.load(request.sourceFile(), options);
            var prepared = switch (request.profile()) {
                case REALTIME_FAST -> Pipelines.realtimeFast(mesh);
                case REALTIME_FULL -> Pipelines.realtime(mesh);
            };
            var packed = MeshPacker.pack(prepared, spec);
            var bounds = prepared.boundsOrNull();
            var bytes = MgiPackedMeshCodec.write(packed, bounds == null ? null : bounds.aabb());
            digest = ContentDigest.sha256(bytes);
            stamp.verifyInputs();
            publish(output, stampFile, bytes, stamp, digest);
        }
        return new MeshCookResult(request.assetId(), TYPE_ID, output, digest, List.of());
    }

    private static void publish(Path output, Path stampFile, byte[] bytes, CookStamp stamp, ContentDigest digest) throws IOException {
        Path dir = output.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path meshTmp = Files.createTempFile(dir, ".mesh-", ".tmp");
        try {
            Path stampTmp = Files.createTempFile(dir, ".stamp-", ".tmp");
            try {
                Files.write(meshTmp, bytes);
                stamp.write(stampTmp, digest);
                // Readers verify the digest, including between these renames or after an interrupted cook.
                Files.move(meshTmp, output, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                Files.move(stampTmp, stampFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(stampTmp);
            }
        } finally {
            Files.deleteIfExists(meshTmp);
        }
    }
}
