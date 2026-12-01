package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;

/**
 * Checks that the serialized form of a manifest fits the wire caps. The domain does not know
 * the serialization format, so the check is a port implemented next to the serializer.
 */
@FunctionalInterface
public interface ManifestWireSize {

    /**
     * @param manifest the manifest to size
     * @throws IllegalArgumentException when its serialized form exceeds a cap
     */
    void verify(GradingManifest manifest);
}
