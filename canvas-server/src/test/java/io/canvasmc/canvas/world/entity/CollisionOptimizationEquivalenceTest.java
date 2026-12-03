package io.canvasmc.canvas.world.entity;

import ca.spottedleaf.moonrise.patches.collisions.CollisionUtil;
import ca.spottedleaf.moonrise.patches.collisions.shape.CollisionVoxelShape;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.BreezeWindCharge;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.entity.vehicle.boat.ChestBoat;
import net.minecraft.world.entity.vehicle.boat.Raft;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Compares each allocation free collision helper with the Vanilla code it replaces. Results must be
 * bit-identical, so doubles are compared by their raw bits, which also tells positive and negative zero apart.
 */
@Tag("Collision")
class CollisionOptimizationEquivalenceTest {

    private static final long SEED = 0x5EEDC0111DL;
    private static final int[] BLOCK_COORDINATES = {0, 1, -1, 2, -2, 15, -16, 63, -64, 319, 29_999_999, -30_000_000};

    private static List<VoxelShape> shapes;

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        final Set<VoxelShape> found = Collections.newSetFromMap(new IdentityHashMap<>());
        for (final Block block : BuiltInRegistries.BLOCK) {
            for (final BlockState state : block.getStateDefinition().getPossibleStates()) {
                addShape(found, () -> state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
                addShape(found, () -> state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
            }
        }
        shapes = new ArrayList<>(found);
        assertFalse(shapes.isEmpty(), "no block shapes found");
    }

    private static void addShape(final Set<VoxelShape> found, final java.util.function.Supplier<VoxelShape> shape) {
        try {
            final VoxelShape value = shape.get();
            if (!value.isEmpty()) {
                found.add(value);
            }
        } catch (final RuntimeException ignored) {
            // shapes that need a real level or entity context are not interesting here
        }
    }

    @Test
    void movedShapeIntersectionMatchesMovedShape() {
        final Random random = new Random(SEED);
        int checked = 0;
        for (final VoxelShape original : shapes) {
            for (int trial = 0; trial < 24; ++trial) {
                // half of the trials start from a shape that already carries an offset
                final VoxelShape shape = random.nextBoolean() ? original : original.move(coordinate(random), coordinate(random), coordinate(random));
                final int x = BLOCK_COORDINATES[random.nextInt(BLOCK_COORDINATES.length)];
                final int y = BLOCK_COORDINATES[random.nextInt(BLOCK_COORDINATES.length)];
                final int z = BLOCK_COORDINATES[random.nextInt(BLOCK_COORDINATES.length)];
                final AABB box = boxNear(random, shape, x, y, z);

                final VoxelShape moved = shape.move((double)x, (double)y, (double)z);
                final boolean expected = CollisionUtil.voxelShapeIntersectNoEmpty(moved, box);
                final CollisionVoxelShape collisionShape = (CollisionVoxelShape)shape;
                final double offsetX = EntityCollisionMath.movedShapeOffset(collisionShape.moonrise$offsetX(), (double)x);
                final double offsetY = EntityCollisionMath.movedShapeOffset(collisionShape.moonrise$offsetY(), (double)y);
                final double offsetZ = EntityCollisionMath.movedShapeOffset(collisionShape.moonrise$offsetZ(), (double)z);

                assertSameBits(((CollisionVoxelShape)moved).moonrise$offsetX(), offsetX, "offset x of " + shape);
                assertSameBits(((CollisionVoxelShape)moved).moonrise$offsetY(), offsetY, "offset y of " + shape);
                assertSameBits(((CollisionVoxelShape)moved).moonrise$offsetZ(), offsetZ, "offset z of " + shape);

                final boolean actual = CollisionUtil.voxelShapeIntersectNoEmpty(shape, offsetX, offsetY, offsetZ, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
                assertEquals(expected, actual, () -> "intersection of " + shape + " moved by " + x + " " + y + " " + z + " with " + box);

                if (((CollisionVoxelShape)shape).moonrise$getSingleAABBRepresentation() == null) {
                    for (final double move : new double[]{-1.0, -0.5, -0.08, -1.0E-7, 1.0E-7, 0.08, 0.5, 1.0}) {
                        final double expectedY = CollisionUtil.collideY(moved, box, move);
                        final double actualY = CollisionUtil.collideYVoxel(shape, offsetX, offsetY, offsetZ, box, move);
                        assertSameBits(expectedY, actualY, "collideY of " + shape + " moved by " + x + " " + y + " " + z + " with " + box + " moving " + move);
                    }
                }
                ++checked;
            }
        }
        assertFalse(checked == 0);
    }

    @Test
    void collideYBoundsMatchesAABB() {
        final Random random = new Random(SEED + 1);
        for (int trial = 0; trial < 200_000; ++trial) {
            final AABB target = randomBox(random, 0.0, 0.0, 0.0);
            final AABB source = randomBox(random, 0.0, 0.0, 0.0);
            final double move = random.nextBoolean() ? -nearBoundary(random) : nearBoundary(random);
            if (Math.abs(move) < CollisionUtil.COLLISION_EPSILON) {
                continue;
            }
            assertSameBits(
                CollisionUtil.collideY(target, source, move),
                CollisionUtil.collideY(target.minX, target.minY, target.minZ, target.maxX, target.maxY, target.maxZ, source, move),
                "collideY of " + target + " with " + source + " moving " + move
            );
        }
    }

    @Test
    void collidedAlongVectorMatchesAABB() {
        final Random random = new Random(SEED + 2);
        for (int trial = 0; trial < 500_000; ++trial) {
            final int bx = random.nextInt(5) - 2;
            final int by = random.nextInt(5) - 2;
            final int bz = random.nextInt(5) - 2;
            final AABB box = randomBox(random, bx, by, bz);
            final double travelX = travel(random);
            final double travelY = travel(random);
            final double travelZ = travel(random);
            final double x1 = bx + nearBoundary(random);
            final double y1 = by + nearBoundary(random);
            final double z1 = bz + nearBoundary(random);
            final double x2 = bx + nearBoundary(random);
            final double y2 = by + nearBoundary(random);
            final double z2 = bz + nearBoundary(random);

            final boolean expected = box.collidedAlongVector(new Vec3(travelX, travelY, travelZ), List.of(new AABB(x1, y1, z1, x2, y2, z2)));
            final boolean actual = EntityCollisionMath.collidedAlongVector(box, travelX, travelY, travelZ, x1, y1, z1, x2, y2, z2);
            if (expected != actual) {
                fail("collidedAlongVector of " + box + " travelling " + travelX + " " + travelY + " " + travelZ + " to " + x1 + " " + y1 + " " + z1 + " " + x2 + " " + y2 + " " + z2 + ": expected " + expected);
            }
        }
    }

    @Test
    void clipHitsMatchesAABB() {
        final Random random = new Random(SEED + 3);
        for (int trial = 0; trial < 500_000; ++trial) {
            final AABB box = randomBox(random, 0.0, 0.0, 0.0);
            final Vec3 from = new Vec3(nearBoundary(random) * 2.0 - 0.5, nearBoundary(random) * 2.0 - 0.5, nearBoundary(random) * 2.0 - 0.5);
            final Vec3 to = random.nextInt(8) == 0 ? from : from.add(travel(random), travel(random), travel(random));
            final boolean expected = AABB.clip(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, from, to).isPresent();
            final boolean actual = EntityCollisionMath.clipHits(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, from.x, from.y, from.z, to.x, to.y, to.z);
            if (expected != actual) {
                fail("clip of " + box + " from " + from + " to " + to + ": expected " + expected);
            }
        }
    }

    @Test
    void intersectsBlockMatchesAABB() {
        final Random random = new Random(SEED + 4);
        for (int trial = 0; trial < 200_000; ++trial) {
            final BlockPos pos = new BlockPos(random.nextInt(5) - 2, random.nextInt(5) - 2, random.nextInt(5) - 2);
            final AABB box = randomBox(random, 0.0, 0.0, 0.0);
            assertEquals(box.intersects(pos), EntityCollisionMath.intersectsBlock(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, pos), () -> box + " and " + pos);
        }
    }

    @Test
    void fluidHeightMatchesFluidState() {
        final Random random = new Random(SEED + 5);
        final BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
        for (int trial = 0; trial < 2_000; ++trial) {
            final TestLevel level = TestLevel.random(random);
            for (final BlockPos pos : BlockPos.betweenClosed(-1, -1, -1, 1, 1, 1)) {
                final FluidState fluidState = level.getFluidState(pos);
                assertSameBits(fluidState.getHeight(level, pos), EntityCollisionMath.fluidHeight(fluidState, level, pos, scratch), "fluid height of " + fluidState + " at " + pos);
            }
        }
    }

    @Test
    void flowMatchesFluidState() {
        final Random random = new Random(SEED + 6);
        final BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
        final BlockPos.MutableBlockPos otherScratch = new BlockPos.MutableBlockPos();
        final double[] flow = new double[3];
        int flowing = 0;
        for (int trial = 0; trial < 20_000; ++trial) {
            final TestLevel level = TestLevel.random(random);
            final BlockPos pos = BlockPos.ZERO;
            final FluidState fluidState = level.getFluidState(pos);
            if (!(fluidState.getType() instanceof FlowingFluid fluid)) {
                continue;
            }
            final Vec3 expected = fluidState.getFlow(level, pos);
            fluid.canvas$getFlow(level, pos, fluidState, scratch, otherScratch, flow);
            assertSameBits(expected.x, flow[0], "flow x of " + fluidState + " in " + level);
            assertSameBits(expected.y, flow[1], "flow y of " + fluidState + " in " + level);
            assertSameBits(expected.z, flow[2], "flow z of " + fluidState + " in " + level);
            if (expected.lengthSqr() != 0.0) {
                ++flowing;
            }
        }
        assertFalse(flowing == 0, "no generated level had any flow");
    }

    @Test
    void boundingBoxBoundsMatchEntityDimensions() {
        final Random random = new Random(SEED + 7);
        final List<EntityDimensions> dimensions = new ArrayList<>();
        for (final EntityType<?> type : BuiltInRegistries.ENTITY_TYPE) {
            dimensions.add(type.getDimensions());
            dimensions.add(type.getDimensions().scale(0.5F));
            dimensions.add(type.getDimensions().scale(1.7F));
        }
        for (int trial = 0; trial < 200_000; ++trial) {
            final EntityDimensions dims = dimensions.get(random.nextInt(dimensions.size()));
            final double x = position(random);
            final double y = position(random);
            final double z = position(random);
            final AABB expected = dims.makeBoundingBox(x, y, z);
            final float halfWidth = dims.width() / 2.0F;
            final String what = dims + " at " + x + " " + y + " " + z;
            assertSameBits(expected.minX, EntityCollisionMath.boundingBoxMin(x, halfWidth, true), "min x of " + what);
            assertSameBits(expected.minY, EntityCollisionMath.boundingBoxMin(y, dims.height(), false), "min y of " + what);
            assertSameBits(expected.minZ, EntityCollisionMath.boundingBoxMin(z, halfWidth, true), "min z of " + what);
            assertSameBits(expected.maxX, EntityCollisionMath.boundingBoxMax(x, halfWidth, true), "max x of " + what);
            assertSameBits(expected.maxY, EntityCollisionMath.boundingBoxMax(y, dims.height(), false), "max y of " + what);
            assertSameBits(expected.maxZ, EntityCollisionMath.boundingBoxMax(z, halfWidth, true), "max z of " + what);
        }
    }

    @Test
    void overriddenBoxMethodsAreDetected() {
        for (final Class<? extends Entity> type : List.of(Boat.class, ChestBoat.class, Raft.class, Pig.class, Zombie.class)) {
            assertTrue(EntityCollisionMath.usesDefaultBoundingBox(type), type.getName());
            assertTrue(EntityCollisionMath.usesDefaultFluidInteractionBox(type), type.getName());
        }
        // these override makeBoundingBox(Vec3)
        for (final Class<? extends Entity> type : List.of(Shulker.class, Interaction.class, AbstractWindCharge.class, WindCharge.class, BreezeWindCharge.class)) {
            assertFalse(EntityCollisionMath.usesDefaultBoundingBox(type), type.getName());
        }
    }

    @Test
    void fluidInteractionBoxBoundsMatchDeflate() {
        final Random random = new Random(SEED + 8);
        for (int trial = 0; trial < 200_000; ++trial) {
            final double x = position(random);
            final double y = position(random);
            final double z = position(random);
            final AABB bb = new AABB(x, y, z, x + nearBoundary(random) * 2.0, y + nearBoundary(random) * 2.0, z + nearBoundary(random) * 2.0);
            final AABB expected = bb.deflate(0.001);
            // the bounds EntityFluidInteraction#update computes
            final double deflate = -0.001;
            final double x1 = bb.minX - deflate;
            final double y1 = bb.minY - deflate;
            final double z1 = bb.minZ - deflate;
            final double x2 = bb.maxX + deflate;
            final double y2 = bb.maxY + deflate;
            final double z2 = bb.maxZ + deflate;
            assertSameBits(expected.minX, Math.min(x1, x2), "min x of " + bb);
            assertSameBits(expected.minY, Math.min(y1, y2), "min y of " + bb);
            assertSameBits(expected.minZ, Math.min(z1, z2), "min z of " + bb);
            assertSameBits(expected.maxX, Math.max(x1, x2), "max x of " + bb);
            assertSameBits(expected.maxY, Math.max(y1, y2), "max y of " + bb);
            assertSameBits(expected.maxZ, Math.max(z1, z2), "max z of " + bb);
        }
    }

    private static double position(final Random random) {
        return switch (random.nextInt(5)) {
            case 0 -> random.nextInt(64) - 32 + nearBoundary(random);
            case 1 -> -0.0;
            case 2 -> random.nextInt(60_000_000) - 30_000_000 + random.nextDouble();
            case 3 -> (random.nextInt(2048) - 1024) / 32.0;
            default -> random.nextDouble() * 512.0 - 256.0;
        };
    }

    private static void assertSameBits(final double expected, final double actual, final String what) {
        if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(actual)) {
            fail(what + ": expected " + expected + " but was " + actual);
        }
    }

    private static void assertSameBits(final float expected, final float actual, final String what) {
        if (Float.floatToRawIntBits(expected) != Float.floatToRawIntBits(actual)) {
            fail(what + ": expected " + expected + " but was " + actual);
        }
    }

    // values on and right next to the 1/16 grid and the collision epsilon, where differences would show
    private static double nearBoundary(final Random random) {
        final double base = random.nextInt(17) / 16.0;
        return switch (random.nextInt(8)) {
            case 0 -> base;
            case 1 -> base + CollisionUtil.COLLISION_EPSILON;
            case 2 -> base - CollisionUtil.COLLISION_EPSILON;
            case 3 -> Math.nextUp(base);
            case 4 -> Math.nextDown(base);
            case 5 -> base + 0.001;
            case 6 -> base - 0.001;
            default -> random.nextDouble();
        };
    }

    private static double travel(final Random random) {
        return switch (random.nextInt(6)) {
            case 0 -> 0.0;
            case 1 -> -0.0;
            case 2 -> (random.nextBoolean() ? 1.0 : -1.0) * CollisionUtil.COLLISION_EPSILON;
            case 3 -> -0.04;
            default -> random.nextDouble() * 2.0 - 1.0;
        };
    }

    private static double coordinate(final Random random) {
        return switch (random.nextInt(4)) {
            case 0 -> 0.0;
            case 1 -> -0.0;
            case 2 -> random.nextInt(9) - 4;
            default -> (random.nextInt(33) - 16) / 16.0;
        };
    }

    private static AABB randomBox(final Random random, final double x, final double y, final double z) {
        return new AABB(
            x + nearBoundary(random) * 1.5 - 0.25, y + nearBoundary(random) * 1.5 - 0.25, z + nearBoundary(random) * 1.5 - 0.25,
            x + nearBoundary(random) * 1.5 - 0.25, y + nearBoundary(random) * 1.5 - 0.25, z + nearBoundary(random) * 1.5 - 0.25
        );
    }

    // a box touching, overlapping or just missing the moved shape
    private static AABB boxNear(final Random random, final VoxelShape shape, final int x, final int y, final int z) {
        final CollisionVoxelShape collisionShape = (CollisionVoxelShape)shape;
        final double baseX = x + collisionShape.moonrise$offsetX();
        final double baseY = y + collisionShape.moonrise$offsetY();
        final double baseZ = z + collisionShape.moonrise$offsetZ();
        if (random.nextInt(4) == 0) {
            // boat sized, resting on or slightly above the shape's top
            final AABB bounds = shape.bounds();
            final double top = y + bounds.maxY + (random.nextBoolean() ? 0.0 : nearBoundary(random) * 0.01);
            final double minX = x + bounds.minX + nearBoundary(random) - 0.5;
            final double minZ = z + bounds.minZ + nearBoundary(random) - 0.5;
            return new AABB(minX, top - (random.nextBoolean() ? 0.001 : 0.0), minZ, minX + 1.375, top + 0.5625, minZ + 1.375);
        }
        return randomBox(random, baseX, baseY, baseZ);
    }

    // a 3x3x3 area of fluids, waterlogged leaves, slabs and solid blocks around the origin, read with Vanilla semantics
    private static final class TestLevel implements BlockGetter {

        private final Map<BlockPos, BlockState> states = new HashMap<>();

        static TestLevel random(final Random random) {
            final TestLevel level = new TestLevel();
            for (final BlockPos pos : BlockPos.betweenClosed(-1, -1, -1, 1, 2, 1)) {
                level.states.put(pos.immutable(), randomState(random));
            }
            // the block in the middle is always a fluid
            level.states.put(BlockPos.ZERO, fluidBlock(random));
            return level;
        }

        private static BlockState randomState(final Random random) {
            return switch (random.nextInt(9)) {
                case 0, 1 -> Blocks.AIR.defaultBlockState();
                case 2, 3 -> fluidBlock(random);
                case 4 -> Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, random.nextBoolean());
                case 5 -> Blocks.STONE_SLAB.defaultBlockState()
                    .setValue(SlabBlock.TYPE, SlabType.values()[random.nextInt(2)])
                    .setValue(BlockStateProperties.WATERLOGGED, random.nextBoolean());
                case 6 -> Blocks.STONE.defaultBlockState();
                case 7 -> Blocks.OAK_FENCE.defaultBlockState();
                default -> Blocks.ICE.defaultBlockState();
            };
        }

        private static BlockState fluidBlock(final Random random) {
            final boolean lava = random.nextInt(5) == 0;
            if (random.nextInt(3) == 0) {
                return (lava ? Blocks.LAVA : Blocks.WATER).defaultBlockState();
            }
            final FlowingFluid fluid = lava ? Fluids.LAVA : Fluids.WATER;
            final FluidState state = fluid.getFlowing(1 + random.nextInt(8), random.nextInt(4) == 0);
            return state.createLegacyBlock();
        }

        @Override
        public @Nullable BlockEntity getBlockEntity(final BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(final BlockPos pos) {
            return this.states.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public @Nullable BlockState getBlockStateIfLoaded(final BlockPos pos) {
            return this.getBlockState(pos);
        }

        @Override
        public @Nullable FluidState getFluidIfLoaded(final BlockPos pos) {
            return this.getFluidState(pos);
        }

        @Override
        public FluidState getFluidState(final BlockPos pos) {
            return this.getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinY() {
            return -64;
        }

        @Override
        public String toString() {
            return this.states.toString();
        }
    }
}
