package io.canvasmc.canvas.world.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Allocation free versions of geometry checks used by entity movement and block effect processing.
 * <p>
 * Every method mirrors the arithmetic of the Vanilla code it replaces, in the same order, so that the
 * results are bit-identical. The Vanilla method each one follows is named in its documentation; keep
 * them in sync when updating.
 */
public final class EntityCollisionMath {

    private EntityCollisionMath() {
    }

    /**
     * Same result as {@link FluidState#getHeight(BlockGetter, BlockPos)}, without allocating the
     * block position above for flowing fluids. The scratch position is overwritten.
     */
    public static float fluidHeight(final FluidState fluidState, final BlockGetter level, final BlockPos pos, final BlockPos.MutableBlockPos scratch) {
        // FlowingFluid#getHeight and FlowingFluid#hasSameAbove, which no Vanilla fluid overrides
        if (fluidState.getType() instanceof FlowingFluid) {
            scratch.set(pos.getX(), pos.getY() + 1, pos.getZ());
            final float height = fluidState.getType().isSame(level.getFluidState(scratch).getType()) ? 1.0F : fluidState.getOwnHeight();
            if (CollisionOptimizationVerifier.ENABLED) {
                final float expected = fluidState.getHeight(level, pos);
                CollisionOptimizationVerifier.check("fluidHeight", CollisionOptimizationVerifier.sameBits(height, expected), pos.immutable(), fluidState, height, expected);
            }
            return height;
        }
        return fluidState.getHeight(level, pos);
    }

    private static final ClassValue<Boolean> DEFAULT_BOUNDING_BOX = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            return !overrides(type, "makeBoundingBox", Vec3.class);
        }
    };
    private static final ClassValue<Boolean> DEFAULT_FLUID_INTERACTION_BOX = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            return !overrides(type, "getFluidInteractionBox");
        }
    };

    // whether a subclass of Entity redeclares the method, a failed lookup on Entity itself counts as overridden
    private static boolean overrides(final Class<?> type, final String name, final Class<?>... parameters) {
        try {
            Entity.class.getDeclaredMethod(name, parameters);
        } catch (final NoSuchMethodException exception) {
            return true;
        }
        for (Class<?> current = type; current != null && current != Entity.class; current = current.getSuperclass()) {
            try {
                current.getDeclaredMethod(name, parameters);
                return true;
            } catch (final NoSuchMethodException ignored) {
                // keep looking in the superclass
            }
        }
        return false;
    }

    /**
     * Whether the entity's {@code makeBoundingBox(Vec3)} is the one of {@link Entity}, so that
     * {@link #boundingBoxMin} and {@link #boundingBoxMax} give the bounds of the box it would create.
     */
    public static boolean usesDefaultBoundingBox(final Entity entity) {
        return DEFAULT_BOUNDING_BOX.get(entity.getClass());
    }

    public static boolean usesDefaultBoundingBox(final Class<? extends Entity> type) {
        return DEFAULT_BOUNDING_BOX.get(type);
    }

    /**
     * Whether the entity's {@link Entity#getFluidInteractionBox()} is the one of {@link Entity}, so that without a
     * vehicle the fluid interaction box is the bounding box deflated by 0.001.
     */
    public static boolean usesDefaultFluidInteractionBox(final Entity entity) {
        return DEFAULT_FLUID_INTERACTION_BOX.get(entity.getClass());
    }

    public static boolean usesDefaultFluidInteractionBox(final Class<? extends Entity> type) {
        return DEFAULT_FLUID_INTERACTION_BOX.get(type);
    }

    /**
     * Lower bound on one axis of {@code EntityDimensions#makeBoundingBox(x, y, z)}: pass the coordinate and half the
     * width ({@code width / 2.0F}) for x and z, or the y coordinate and the height for y with {@code centered} false.
     */
    public static double boundingBoxMin(final double coordinate, final float extent, final boolean centered) {
        return centered ? Math.min(coordinate - extent, coordinate + extent) : Math.min(coordinate, coordinate + extent);
    }

    /**
     * Upper bound on one axis of {@code EntityDimensions#makeBoundingBox(x, y, z)}, see {@link #boundingBoxMin}.
     */
    public static double boundingBoxMax(final double coordinate, final float extent, final boolean centered) {
        return centered ? Math.max(coordinate - extent, coordinate + extent) : Math.max(coordinate, coordinate + extent);
    }

    /**
     * Same result as
     * {@code boxAtFrom.collidedAlongVector(new Vec3(travelX, travelY, travelZ), List.of(new AABB(x1, y1, z1, x2, y2, z2)))}.
     */
    public static boolean collidedAlongVector(
        final AABB boxAtFrom,
        final double travelX, final double travelY, final double travelZ,
        final double x1, final double y1, final double z1,
        final double x2, final double y2, final double z2
    ) {
        return collidedAlongVector(
            boxAtFrom.minX, boxAtFrom.minY, boxAtFrom.minZ, boxAtFrom.maxX, boxAtFrom.maxY, boxAtFrom.maxZ,
            travelX, travelY, travelZ,
            x1, y1, z1, x2, y2, z2
        );
    }

    /**
     * {@link #collidedAlongVector(AABB, double, double, double, double, double, double, double, double, double)} for
     * a box given by its bounds.
     */
    public static boolean collidedAlongVector(
        final double boxMinX, final double boxMinY, final double boxMinZ,
        final double boxMaxX, final double boxMaxY, final double boxMaxZ,
        final double travelX, final double travelY, final double travelZ,
        final double x1, final double y1, final double z1,
        final double x2, final double y2, final double z2
    ) {
        // AABB constructor of the target
        final double targetMinX = Math.min(x1, x2);
        final double targetMinY = Math.min(y1, y2);
        final double targetMinZ = Math.min(z1, z2);
        final double targetMaxX = Math.max(x1, x2);
        final double targetMaxY = Math.max(y1, y2);
        final double targetMaxZ = Math.max(z1, z2);

        // AABB#getCenter
        final double fromX = Mth.lerp(0.5, boxMinX, boxMaxX);
        final double fromY = Mth.lerp(0.5, boxMinY, boxMaxY);
        final double fromZ = Mth.lerp(0.5, boxMinZ, boxMaxZ);

        // Vec3#add
        final double toX = fromX + travelX;
        final double toY = fromY + travelY;
        final double toZ = fromZ + travelZ;

        // AABB#inflate(getXsize() * 0.5 - 1.0E-7, ...) followed by the AABB constructor
        final double inflateX = (boxMaxX - boxMinX) * 0.5 - 1.0E-7;
        final double inflateY = (boxMaxY - boxMinY) * 0.5 - 1.0E-7;
        final double inflateZ = (boxMaxZ - boxMinZ) * 0.5 - 1.0E-7;
        final double inflatedX1 = targetMinX - inflateX;
        final double inflatedY1 = targetMinY - inflateY;
        final double inflatedZ1 = targetMinZ - inflateZ;
        final double inflatedX2 = targetMaxX + inflateX;
        final double inflatedY2 = targetMaxY + inflateY;
        final double inflatedZ2 = targetMaxZ + inflateZ;
        final double minX = Math.min(inflatedX1, inflatedX2);
        final double minY = Math.min(inflatedY1, inflatedY2);
        final double minZ = Math.min(inflatedZ1, inflatedZ2);
        final double maxX = Math.max(inflatedX1, inflatedX2);
        final double maxY = Math.max(inflatedY1, inflatedY2);
        final double maxZ = Math.max(inflatedZ1, inflatedZ2);

        if (contains(minX, minY, minZ, maxX, maxY, maxZ, toX, toY, toZ) || contains(minX, minY, minZ, maxX, maxY, maxZ, fromX, fromY, fromZ)) {
            return true;
        }

        return clipHits(minX, minY, minZ, maxX, maxY, maxZ, fromX, fromY, fromZ, toX, toY, toZ);
    }

    // AABB#contains(double, double, double)
    private static boolean contains(
        final double minX, final double minY, final double minZ,
        final double maxX, final double maxY, final double maxZ,
        final double x, final double y, final double z
    ) {
        return x >= minX && x < maxX && y >= minY && y < maxY && z >= minZ && z < maxZ;
    }

    /**
     * Same result as {@code AABB.clip(minX, minY, minZ, maxX, maxY, maxZ, from, to).isPresent()}.
     * <p>
     * AABB#getDirection never resets a found direction back to null, and the scale reference it
     * narrows only matters after the first hit, so the first accepted face is enough to answer.
     */
    public static boolean clipHits(
        final double minX, final double minY, final double minZ,
        final double maxX, final double maxY, final double maxZ,
        final double fromX, final double fromY, final double fromZ,
        final double toX, final double toY, final double toZ
    ) {
        final double dx = toX - fromX;
        final double dy = toY - fromY;
        final double dz = toZ - fromZ;

        if (dx > 1.0E-7) {
            if (clipPoint(dx, dy, dz, minX, minY, maxY, minZ, maxZ, fromX, fromY, fromZ)) {
                return true;
            }
        } else if (dx < -1.0E-7) {
            if (clipPoint(dx, dy, dz, maxX, minY, maxY, minZ, maxZ, fromX, fromY, fromZ)) {
                return true;
            }
        }

        if (dy > 1.0E-7) {
            if (clipPoint(dy, dz, dx, minY, minZ, maxZ, minX, maxX, fromY, fromZ, fromX)) {
                return true;
            }
        } else if (dy < -1.0E-7) {
            if (clipPoint(dy, dz, dx, maxY, minZ, maxZ, minX, maxX, fromY, fromZ, fromX)) {
                return true;
            }
        }

        if (dz > 1.0E-7) {
            return clipPoint(dz, dx, dy, minZ, minX, maxX, minY, maxY, fromZ, fromX, fromY);
        } else if (dz < -1.0E-7) {
            return clipPoint(dz, dx, dy, maxZ, minX, maxX, minY, maxY, fromZ, fromX, fromY);
        }

        return false;
    }

    // AABB#clipPoint with a scale reference of 1.0
    private static boolean clipPoint(
        final double da, final double db, final double dc,
        final double point,
        final double minB, final double maxB,
        final double minC, final double maxC,
        final double fromA, final double fromB, final double fromC
    ) {
        final double s = (point - fromA) / da;
        final double pb = fromB + s * db;
        final double pc = fromC + s * dc;
        return 0.0 < s && s < 1.0 && minB - 1.0E-7 < pb && pb < maxB + 1.0E-7 && minC - 1.0E-7 < pc && pc < maxC + 1.0E-7;
    }

    /**
     * Same result as {@code box.intersects(pos)} for a box given by its bounds.
     */
    public static boolean intersectsBlock(
        final double minX, final double minY, final double minZ,
        final double maxX, final double maxY, final double maxZ,
        final BlockPos pos
    ) {
        // AABB#intersects(BlockPos), the integer additions happen before widening
        final int x = pos.getX();
        final int y = pos.getY();
        final int z = pos.getZ();
        final double otherMaxX = x + 1;
        final double otherMaxY = y + 1;
        final double otherMaxZ = z + 1;
        return minX < otherMaxX && maxX > x && minY < otherMaxY && maxY > y && minZ < otherMaxZ && maxZ > z;
    }

    /**
     * Returns the offset a voxel shape gets when moved, matching VoxelShape#offsetList: a total offset of
     * zero produces an un-offset list, whose offset reads back as positive zero.
     */
    public static double movedShapeOffset(final double currentOffset, final double by) {
        final double offset = currentOffset + by;
        return offset == 0.0 ? 0.0 : offset;
    }
}
