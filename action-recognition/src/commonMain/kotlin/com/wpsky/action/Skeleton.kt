package com.wpsky.action

/** Anatomical sides, independent of the inference model's landmark indices. */
enum class Joint {
    Nose, LeftShoulder, RightShoulder, LeftElbow, RightElbow,
    LeftWrist, RightWrist, LeftHip, RightHip, LeftKnee, RightKnee,
    LeftAnkle, RightAnkle,
}

enum class CoordinateSpace { ImagePixels, NormalizedImage }

/** Missing confidence or observed=false makes this joint unavailable to action rules. */
data class SkeletonJoint(
    val x: Double,
    val y: Double,
    val confidence: Double?,
    val observed: Boolean = true,
)

/**
 * One caller-identified person's skeleton. Coordinates are upright and unmirrored,
 * origin top-left, x right, y down. timestampNs advances action evidence; sampleTimeNs
 * is the original same-clock observation time used for freshness.
 * Width/height describe the upright image. Pixel input may use (0,0) for unknown
 * dimensions; image-relative features then remain unknown. Normalized input requires size.
 * An empty joints map reports missing evidence; it does not manufacture a skeleton.
 */
data class SkeletonFrame(
    val subjectId: String,
    val timestampNs: Long,
    val imageWidth: Int,
    val imageHeight: Int,
    val joints: Map<Joint, SkeletonJoint>,
    val coordinateSpace: CoordinateSpace = CoordinateSpace.ImagePixels,
    /** Original same-clock observation time for output freshness; null means unknown. */
    val sampleTimeNs: Long? = timestampNs,
)
