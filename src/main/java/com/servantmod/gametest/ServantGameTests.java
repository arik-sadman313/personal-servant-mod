package com.servantmod.gametest;

import com.servantmod.ServantMod;
import com.servantmod.data.ServantWorldData;
import com.servantmod.entity.ServantEntity;
import com.servantmod.registry.ModEntityTypes;
import com.servantmod.registry.ModItems;
import com.servantmod.task.CustomCommandParser;
import com.servantmod.task.FarmBlueprint;
import com.servantmod.task.FarmBlueprints;
import com.servantmod.task.FarmType;
import com.servantmod.task.ServantRecipeHelper;
import com.servantmod.task.ServantStorageHelper;
import com.servantmod.task.ServantTask;
import com.servantmod.task.ServantTaskType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;

/**
 * Automated server-side GameTests for NeoForge 1.21.1 validating Servant summoning, naming,
 * command parsing, mining + crafting, farm blueprint construction (Block Farm & Zombie Farm),
 * guarding, and chest storage.
 */
@GameTestHolder(ServantMod.MODID)
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = ServantMod.MODID)
public final class ServantGameTests {
    private ServantGameTests() {}

    @SubscribeEvent
    public static void onRegisterGameTests(RegisterGameTestsEvent event) {
        event.register(ServantGameTests.class);
    }

    private static ServantEntity spawnServant(GameTestHelper helper, Player owner, BlockPos relPos, int num, String name) {
        ServantEntity servant = helper.spawn(ModEntityTypes.SERVANT.get(), relPos);
        servant.setOwner(owner);
        servant.setServantNumber(num);
        servant.setServantName(name);
        servant.setHomePos(helper.absolutePos(relPos));
        ServantWorldData.get(helper.getLevel().getServer()).updateFromEntity(servant);
        return servant;
    }

    @GameTest(template = "test_arena", timeoutTicks = 40)
    public static void testSummonAndNaming(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        ServantWorldData data = ServantWorldData.get(helper.getLevel().getServer());
        int n1 = data.allocateNextServantNumber(owner.getUUID());
        int n2 = data.allocateNextServantNumber(owner.getUUID());
        helper.assertTrue(n2 == n1 + 1, "Servant numbering should increment sequentially");

        ServantEntity s1 = spawnServant(helper, owner, new BlockPos(4, 2, 4), n1, "Servant " + n1);
        ServantEntity s2 = spawnServant(helper, owner, new BlockPos(6, 2, 4), n2, "Servant " + n2);

        List<ServantWorldData.ServantRecord> records = data.getRecordsForOwner(owner.getUUID());
        helper.assertTrue(records.size() >= 2, "Expected at least 2 saved servant records for owner");
        helper.assertTrue(s1.isOwnedBy(owner) && s2.isOwnedBy(owner), "Servants must be owned by player");

        s1.setServantName("Builder Bob");
        helper.assertTrue("Builder Bob".equals(data.getRecord(s1.getUUID()).name()), "Rename must persist to SavedData");
        helper.assertTrue(ModItems.SERVANT_CONTROLLER.get() != null && ModItems.SERVANT_CONTRACT.get() != null, "Items registered");
        helper.succeed();
    }

    @GameTest(template = "test_arena", timeoutTicks = 40)
    public static void testCommandParser(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(5, 1, 5));
        List<ServantTask> chain = CustomCommandParser.parse("get 32 oak logs then build zombie farm then work farm", origin);
        helper.assertTrue(chain.size() == 3, "Expected 3 chained tasks, got " + chain.size());
        helper.assertTrue(chain.get(0).getType() == ServantTaskType.GATHER_ITEM, "Task 0 should be GATHER_ITEM");
        helper.assertTrue("minecraft:oak_log".equals(chain.get(0).getTargetItemId()), "Task 0 item should be oak_log");
        helper.assertTrue(chain.get(0).getTargetCount() == 32, "Task 0 count should be 32");
        helper.assertTrue(chain.get(1).getType() == ServantTaskType.BUILD_FARM && chain.get(1).getFarmType() == FarmType.ZOMBIE_FARM, "Task 1 should be BUILD_FARM ZOMBIE_FARM");
        helper.assertTrue(chain.get(2).getType() == ServantTaskType.WORK_FARM, "Task 2 should be WORK_FARM");

        List<ServantTask> guard = CustomCommandParser.parse("guard 24", origin);
        helper.assertTrue(guard.size() == 1 && guard.get(0).getType() == ServantTaskType.GUARD && guard.get(0).getRadius() == 24, "Guard 24 parsed");

        List<ServantTask> blockFarm = CustomCommandParser.parse("make block farm", origin);
        helper.assertTrue(blockFarm.size() == 1 && blockFarm.get(0).getFarmType() == FarmType.BLOCK_FARM, "Block farm parsed");
        helper.succeed();
    }

    @GameTest(template = "test_arena", timeoutTicks = 240)
    public static void testGatherAndCraft(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(4, 2, 4), 1, "Servant 1");

        helper.setBlock(new BlockPos(6, 2, 4), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(6, 3, 4), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(6, 4, 4), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(5, 4, 4), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(7, 4, 4), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(6, 4, 3), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(6, 4, 5), Blocks.OAK_LEAVES);
        servant.assignTask(ServantTask.gather("minecraft:chest", 1, false, false), true);

        helper.succeedWhen(() -> {
            var plansChest = ServantRecipeHelper.findCraftingPlans(helper.getLevel(), Items.CHEST);
            var plansPlanks = ServantRecipeHelper.findCraftingPlans(helper.getLevel(), Items.OAK_PLANKS);
            var rawMiss = ServantRecipeHelper.findMissingRawMaterialForCraftOrSmelt(
                    helper.getLevel(), servant.getInventory(), null, Items.CHEST, ServantRecipeHelper.newVisitedSet());
            helper.assertTrue(servant.getInventory().countItem(Items.CHEST) >= 1,
                    "Servant should mine oak logs and craft a chest. Status=" + servant.getStatusMessage()
                            + " mined=" + servant.getBlocksMined()
                            + " logs=" + servant.getInventory().countItem(Items.OAK_LOG)
                            + " planks=" + servant.getInventory().countItem(Items.OAK_PLANKS)
                            + " chestPlans=" + plansChest.size()
                            + " plankPlans=" + plansPlanks.size()
                            + " rawMiss=" + rawMiss);
            helper.assertTrue(servant.getBlocksMined() >= 1, "Servant should have mined at least 1 log");
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 400)
    public static void testBuildBlockFarm(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(2, 2, 2), 1, "Servant 1");

        FarmBlueprint bp = FarmBlueprints.get(FarmType.BLOCK_FARM);
        for (Map.Entry<Item, Integer> entry : bp.materialSummary().entrySet()) {
            int maxStack = Math.max(1, entry.getKey().getDefaultMaxStackSize());
            int rem = entry.getValue() + 8;
            while (rem > 0) {
                int chunk = Math.min(maxStack, rem);
                servant.getInventory().insertStack(new ItemStack(entry.getKey(), chunk));
                rem -= chunk;
            }
        }

        BlockPos relOrigin = new BlockPos(5, 2, 5);
        servant.assignTask(ServantTask.buildFarm(FarmType.BLOCK_FARM, helper.absolutePos(relOrigin), false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Block farm build did not finish: status=" + servant.getStatusMessage()
                            + " placed=" + servant.getBlocksPlaced()
                            + " mined=" + servant.getBlocksMined()
                            + " pos=" + servant.blockPosition()
                            + " origin=" + helper.absolutePos(relOrigin)
                            + " prog=" + servant.getCurrentTask().getProgressCurrent() + "/" + servant.getCurrentTask().getProgressTotal());
            helper.assertBlockPresent(Blocks.CHEST, relOrigin.offset(3, 1, 2));
            helper.assertBlockPresent(Blocks.HOPPER, relOrigin.offset(3, 1, 1));
            helper.assertBlockPresent(Blocks.WATER, relOrigin.offset(1, 2, 1));
            helper.assertBlockPresent(Blocks.LAVA, relOrigin.offset(4, 2, 1));
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 1600)
    public static void testBuildZombieFarm(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(2, 2, 2), 1, "Servant 1");

        FarmBlueprint bp = FarmBlueprints.get(FarmType.ZOMBIE_FARM);
        for (Map.Entry<Item, Integer> entry : bp.materialSummary().entrySet()) {
            int amount = entry.getKey() == Items.WATER_BUCKET ? 2 : entry.getValue() + 16;
            int maxStack = Math.max(1, entry.getKey().getDefaultMaxStackSize());
            int remaining = amount;
            while (remaining > 0) {
                int chunk = Math.min(maxStack, remaining);
                servant.getInventory().insertStack(new ItemStack(entry.getKey(), chunk));
                remaining -= chunk;
            }
        }
        BlockPos relChest = new BlockPos(1, 2, 2);
        helper.setBlock(relChest, Blocks.CHEST);
        BlockPos absChest = helper.absolutePos(relChest);
        servant.setStoragePos(absChest);
        for (int i = 0; i < 6; i++) {
            ServantStorageHelper.depositStack(helper.getLevel(), absChest, new ItemStack(Items.COBBLESTONE, 64));
        }

        BlockPos relOrigin = new BlockPos(4, 2, 4);
        servant.assignTask(ServantTask.buildFarm(FarmType.ZOMBIE_FARM, helper.absolutePos(relOrigin), false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Zombie farm build did not finish: status=" + servant.getStatusMessage()
                            + " placed=" + servant.getBlocksPlaced()
                            + " mined=" + servant.getBlocksMined()
                            + " pos=" + servant.blockPosition()
                            + " origin=" + helper.absolutePos(relOrigin)
                            + " blockAtOrigin=" + helper.getBlockState(relOrigin)
                            + " prog=" + servant.getCurrentTask().getProgressCurrent() + "/" + servant.getCurrentTask().getProgressTotal());
            helper.assertBlockPresent(Blocks.CHEST, relOrigin.offset(4, 1, 2));
            helper.assertBlockPresent(Blocks.TORCH, relOrigin.offset(3, 1, 2));
            helper.assertBlockPresent(Blocks.HOPPER, relOrigin.offset(4, 1, 4));
            helper.assertBlockPresent(Blocks.COBBLESTONE_SLAB, relOrigin.offset(4, 2, 3));
            helper.assertBlockPresent(Blocks.OAK_FENCE_GATE, relOrigin.offset(4, 9, 4));
            helper.assertBlockPresent(Blocks.WATER, relOrigin.offset(1, 9, 4));
            helper.assertBlockPresent(Blocks.COBBLESTONE, relOrigin.offset(4, 12, 4));
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 240)
    public static void testGuardAndDeposit(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(5, 2, 5), 1, "Servant 1");
        servant.getInventory().insertStack(new ItemStack(Items.DIAMOND_SWORD, 1));
        servant.getInventory().insertStack(new ItemStack(Items.COBBLESTONE, 16));

        BlockPos relChest = new BlockPos(5, 2, 2);
        helper.setBlock(relChest, Blocks.CHEST);
        BlockPos absChest = helper.absolutePos(relChest);
        servant.setStoragePos(absChest);

        var zombie = helper.spawn(EntityType.ZOMBIE, new Vec3(7.5, 2.0, 5.5));
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        servant.assignTaskList(List.of(
                ServantTask.guard(helper.absolutePos(new BlockPos(5, 2, 5)), 10, true, false)
        ), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getMobsDefeated() >= 1, "Guard servant must defeat the zombie");
            int moved = ServantStorageHelper.depositStack(helper.getLevel(), absChest, new ItemStack(Items.COBBLESTONE, 4));
            helper.assertTrue(moved == 4 && ServantStorageHelper.countInStorage(helper.getLevel(), absChest, Items.COBBLESTONE) >= 4,
                    "Storage chest helper must deposit items");
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 240)
    public static void testBuildingProtection(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        // Cabin wall + furniture (oak logs near planks, slab, torch, glass)
        helper.setBlock(new BlockPos(5, 2, 3), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(5, 3, 3), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(7, 2, 3), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(7, 3, 3), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(6, 2, 3), Blocks.OAK_PLANKS);
        helper.setBlock(new BlockPos(6, 3, 3), Blocks.OAK_PLANKS);
        helper.setBlock(new BlockPos(6, 2, 4), Blocks.OAK_SLAB);
        helper.setBlock(new BlockPos(5, 2, 4), Blocks.GLASS);
        helper.setBlock(new BlockPos(6, 4, 3), Blocks.TORCH);

        // Real natural oak tree on opposite side
        helper.setBlock(new BlockPos(14, 2, 10), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(14, 3, 10), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(14, 4, 10), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(13, 4, 10), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(15, 4, 10), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(14, 4, 9), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(14, 4, 11), Blocks.OAK_LEAVES);

        // Spawn closer to the cabin so unprotected search would break the cabin first
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(7, 2, 6), 1, "Servant 1");
        servant.assignTask(ServantTask.gather("minecraft:oak_log", 2, false, false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Oak log gather should finish: status=" + servant.getStatusMessage());
            helper.assertTrue(servant.getInventory().countItem(Items.OAK_LOG) >= 2,
                    "Should gather 2 natural oak logs");
            helper.assertBlockPresent(Blocks.OAK_LOG, new BlockPos(5, 2, 3));
            helper.assertBlockPresent(Blocks.OAK_LOG, new BlockPos(5, 3, 3));
            helper.assertBlockPresent(Blocks.OAK_LOG, new BlockPos(7, 2, 3));
            helper.assertBlockPresent(Blocks.OAK_LOG, new BlockPos(7, 3, 3));
            helper.assertBlockPresent(Blocks.OAK_PLANKS, new BlockPos(6, 2, 3));
            helper.assertBlockPresent(Blocks.OAK_SLAB, new BlockPos(6, 2, 4));
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 1600)
    public static void testSurfaceDirtNoTrap(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        // Lay two soil layers across arena: y=2 dirt, y=3 grass block (stone underneath at y=1)
        for (int x = 1; x <= 18; x++) {
            for (int z = 1; z <= 18; z++) {
                helper.setBlock(new BlockPos(x, 2, z), Blocks.DIRT);
                helper.setBlock(new BlockPos(x, 3, z), Blocks.GRASS_BLOCK);
            }
        }
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(3, 4, 3), 1, "Servant 1");
        servant.assignTask(ServantTask.gather("minecraft:dirt", 64, false, false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Dirt order must complete all 64 dirt: status=" + servant.getStatusMessage()
                            + " dirt=" + servant.getInventory().countItem(Items.DIRT)
                            + " pos=" + servant.blockPosition());
            helper.assertTrue(servant.getInventory().countItem(Items.DIRT) >= 64,
                    "Expected 64 dirt, got " + servant.getInventory().countItem(Items.DIRT));
            BlockPos minAbs = helper.absolutePos(new BlockPos(0, 3, 0));
            helper.assertTrue(servant.blockPosition().getY() >= minAbs.getY(),
                    "Servant must stay on surface (Y >= " + minAbs.getY() + "), got Y=" + servant.blockPosition().getY());
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 400)
    public static void testCobbleProtectionAndNaturalStone(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        // Protected cobblestone house wall + chest nearby
        for (int x = 4; x <= 6; x++) {
            helper.setBlock(new BlockPos(x, 2, 4), Blocks.COBBLESTONE);
            helper.setBlock(new BlockPos(x, 3, 4), Blocks.COBBLESTONE);
        }
        helper.setBlock(new BlockPos(5, 2, 5), Blocks.CHEST);

        // Exposed natural stone farther away
        helper.setBlock(new BlockPos(14, 2, 10), Blocks.STONE);
        helper.setBlock(new BlockPos(15, 2, 10), Blocks.STONE);
        helper.setBlock(new BlockPos(14, 2, 11), Blocks.STONE);
        helper.setBlock(new BlockPos(15, 2, 11), Blocks.STONE);

        ServantEntity servant = spawnServant(helper, owner, new BlockPos(7, 2, 7), 1, "Servant 1");
        servant.getInventory().insertStack(new ItemStack(Items.IRON_PICKAXE, 1));
        servant.assignTask(ServantTask.gather("minecraft:cobblestone", 4, false, false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Stone mining should finish: status=" + servant.getStatusMessage());
            helper.assertTrue(servant.getInventory().countItem(Items.COBBLESTONE) >= 4,
                    "Expected 4 cobblestone from natural stone");
            helper.assertBlockPresent(Blocks.COBBLESTONE, new BlockPos(4, 2, 4));
            helper.assertBlockPresent(Blocks.COBBLESTONE, new BlockPos(5, 2, 4));
            helper.assertBlockPresent(Blocks.COBBLESTONE, new BlockPos(6, 2, 4));
            helper.assertBlockPresent(Blocks.COBBLESTONE, new BlockPos(5, 3, 4));
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 1200)
    public static void testZombieFarmPartialBuildReportsMissing(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(2, 2, 2), 1, "Servant 1");
        // Give basic cobble + wood/torches/slab/gate, but deliberately omit Hoppers and Water Buckets
        for (int i = 0; i < 6; i++) {
            servant.getInventory().insertStack(new ItemStack(Items.COBBLESTONE, 64));
        }
        servant.getInventory().insertStack(new ItemStack(Items.CHEST, 1));
        servant.getInventory().insertStack(new ItemStack(Items.COBBLESTONE_SLAB, 1));
        servant.getInventory().insertStack(new ItemStack(Items.OAK_FENCE_GATE, 1));
        servant.getInventory().insertStack(new ItemStack(Items.TORCH, 8));

        BlockPos relOrigin = new BlockPos(4, 2, 4);
        servant.assignTask(ServantTask.buildFarm(FarmType.ZOMBIE_FARM, helper.absolutePos(relOrigin), false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getBlocksPlaced() >= 200,
                    "Zombie farm should build all available parts (~280+ blocks) without stalling at step 0, placed="
                            + servant.getBlocksPlaced() + " status=" + servant.getStatusMessage());
            helper.assertTrue(servant.getStatusMessage().startsWith("Paused (") && servant.getStatusMessage().contains("Hopper"),
                    "Expected clear pause status reporting missing Hopper, got: " + servant.getStatusMessage());
            helper.assertBlockPresent(Blocks.CHEST, relOrigin.offset(4, 1, 2));
            helper.assertBlockPresent(Blocks.COBBLESTONE, relOrigin.offset(4, 12, 4));
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 600)
    public static void testFishingWithRod(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        // Build raised dry shoreline at relY=2 with an open 3x3 pond inside
        for (int x = 5; x <= 14; x++) {
            for (int z = 5; z <= 12; z++) {
                boolean isWater = (x >= 10 && x <= 12 && z >= 7 && z <= 9);
                helper.setBlock(new BlockPos(x, 2, z), isWater ? Blocks.WATER : Blocks.GRASS_BLOCK);
            }
        }
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(7, 3, 8), 1, "Servant 1");
        // Fishing rod placed ONLY in backpack (tests auto-equipping into MAINHAND + shore fishing)
        servant.getInventory().insertStack(new ItemStack(Items.FISHING_ROD, 1));

        List<ServantTask> fishOrder = CustomCommandParser.parse("get me 2 fish", helper.absolutePos(new BlockPos(7, 3, 8)));
        helper.assertTrue(fishOrder.size() == 1 && "fish".equals(fishOrder.get(0).getTargetItemId()),
                "Command 'get me 2 fish' should parse cleanly as generic fish task");
        servant.assignTask(fishOrder.get(0), true);

        helper.succeedWhen(() -> {
            int rawFish = servant.getInventory().countItem(Items.COD)
                    + servant.getInventory().countItem(Items.SALMON)
                    + servant.getInventory().countItem(Items.TROPICAL_FISH)
                    + servant.getInventory().countItem(Items.PUFFERFISH);
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Fishing order must finish completely: status=" + servant.getStatusMessage()
                            + " fish=" + rawFish
                            + " held=" + servant.getMainHandItem().getItem()
                            + " pos=" + servant.blockPosition());
            helper.assertTrue(rawFish >= 2, "Expected at least 2 caught fish, got " + rawFish);
            helper.assertTrue(servant.getMainHandItem().is(Items.FISHING_ROD),
                    "Servant must visibly hold Fishing Rod in main hand when fishing");
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 600)
    public static void testAutoCraftPickaxeForStone(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        // Natural oak tree with non-persistent leaves
        helper.setBlock(new BlockPos(5, 2, 5), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(5, 3, 5), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(5, 4, 5), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(4, 4, 5), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(6, 4, 5), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(5, 4, 4), Blocks.OAK_LEAVES);
        helper.setBlock(new BlockPos(5, 4, 6), Blocks.OAK_LEAVES);

        // Exposed natural stone blocks (without pre-giving any pickaxe)
        helper.setBlock(new BlockPos(12, 2, 5), Blocks.STONE);
        helper.setBlock(new BlockPos(13, 2, 5), Blocks.STONE);
        helper.setBlock(new BlockPos(12, 2, 6), Blocks.STONE);

        ServantEntity servant = spawnServant(helper, owner, new BlockPos(8, 2, 8), 1, "Servant 1");
        servant.assignTask(ServantTask.gather("minecraft:cobblestone", 2, false, false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Empty-handed stone order should chop wood -> craft Wooden Pickaxe -> mine stone: status="
                            + servant.getStatusMessage()
                            + " cobble=" + servant.getInventory().countItem(Items.COBBLESTONE)
                            + " held=" + servant.getMainHandItem().getItem());
            helper.assertTrue(servant.getInventory().countItem(Items.COBBLESTONE) >= 2,
                    "Expected at least 2 cobblestone after crafting Wooden Pickaxe");
            helper.assertTrue(servant.hasToolMatching(s -> s.is(ItemTags.PICKAXES)),
                    "Servant must craft and keep a Pickaxe");
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 450)
    public static void testEscapeSteepMoundForStone(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        // Steep 5-block dirt mound at (6, 2..6, 6) with an unreachable stone overhang beside cliff drop at (6, 2, 4)
        for (int y = 2; y <= 6; y++) {
            helper.setBlock(new BlockPos(6, y, 6), y == 6 ? Blocks.GRASS_BLOCK : Blocks.DIRT);
        }
        // Walkable stair steps descending down the +X side of the mound
        helper.setBlock(new BlockPos(7, 2, 6), Blocks.DIRT);
        helper.setBlock(new BlockPos(7, 3, 6), Blocks.DIRT);
        helper.setBlock(new BlockPos(7, 4, 6), Blocks.DIRT);
        helper.setBlock(new BlockPos(7, 5, 6), Blocks.GRASS_BLOCK);
        helper.setBlock(new BlockPos(8, 2, 6), Blocks.DIRT);
        helper.setBlock(new BlockPos(8, 3, 6), Blocks.DIRT);
        helper.setBlock(new BlockPos(8, 4, 6), Blocks.GRASS_BLOCK);
        helper.setBlock(new BlockPos(9, 2, 6), Blocks.DIRT);
        helper.setBlock(new BlockPos(9, 3, 6), Blocks.GRASS_BLOCK);

        // Exposed natural stone at ground level (13, 2, 10..12)
        helper.setBlock(new BlockPos(13, 2, 10), Blocks.STONE);
        helper.setBlock(new BlockPos(13, 2, 11), Blocks.STONE);
        helper.setBlock(new BlockPos(13, 2, 12), Blocks.STONE);

        ServantEntity servant = spawnServant(helper, owner, new BlockPos(6, 7, 6), 1, "Servant 1");
        servant.getInventory().insertStack(new ItemStack(Items.STONE_PICKAXE, 1));
        servant.assignTask(ServantTask.gather("minecraft:cobblestone", 3, false, false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Servant must descend steep mound cleanly and mine stone: status=" + servant.getStatusMessage()
                            + " cobble=" + servant.getInventory().countItem(Items.COBBLESTONE)
                            + " pos=" + servant.blockPosition());
            helper.assertTrue(servant.getInventory().countItem(Items.COBBLESTONE) >= 3,
                    "Expected 3 cobblestone");
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 4000)
    public static void testLarge64MixedLogsHarvest(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        // Protected player cabin near spawn
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(2, 3, 2), Blocks.OAK_LOG);
        helper.setBlock(new BlockPos(3, 2, 2), Blocks.OAK_PLANKS);
        helper.setBlock(new BlockPos(3, 3, 2), Blocks.GLASS);
        helper.setBlock(new BlockPos(3, 4, 2), Blocks.TORCH);

        // 12 tall natural trees (6 Oak + 6 Birch, each 6 logs tall with non-persistent canopies = 72 logs)
        int[][] treeCoords = {
                {8, 3}, {12, 3}, {16, 3},
                {8, 7}, {12, 7}, {16, 7},
                {8, 12}, {12, 12}, {16, 12},
                {6, 16}, {11, 16}, {16, 16}
        };
        for (int i = 0; i < treeCoords.length; i++) {
            int tx = treeCoords[i][0];
            int tz = treeCoords[i][1];
            var logBlock = (i % 2 == 0) ? Blocks.OAK_LOG : Blocks.BIRCH_LOG;
            var leafBlock = (i % 2 == 0) ? Blocks.OAK_LEAVES : Blocks.BIRCH_LEAVES;
            for (int y = 2; y <= 7; y++) {
                helper.setBlock(new BlockPos(tx, y, tz), logBlock);
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) {
                        helper.setBlock(new BlockPos(tx, 8, tz), leafBlock);
                    } else {
                        helper.setBlock(new BlockPos(tx + dx, 7, tz + dz), leafBlock);
                    }
                }
            }
        }

        ServantEntity servant = spawnServant(helper, owner, new BlockPos(4, 2, 6), 1, "Servant 1");
        List<ServantTask> cmd = CustomCommandParser.parse("get 64 logs", helper.absolutePos(new BlockPos(4, 2, 6)));
        helper.assertTrue(cmd.size() == 1 && "logs".equals(cmd.get(0).getTargetItemId()),
                "Command 'get 64 logs' must parse as generic logs task");
        servant.assignTask(cmd.get(0), true);

        helper.succeedWhen(() -> {
            int totalLogs = servant.getInventory().countMatching(s -> s.is(ItemTags.LOGS));
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Servant must finish all 64 mixed tree logs without stalling: status=" + servant.getStatusMessage()
                            + " logs=" + totalLogs + " pos=" + servant.blockPosition());
            helper.assertTrue(totalLogs >= 64, "Expected at least 64 logs, got " + totalLogs);
            helper.assertBlockPresent(Blocks.OAK_LOG, new BlockPos(2, 2, 2));
            helper.assertBlockPresent(Blocks.OAK_LOG, new BlockPos(2, 3, 2));
            helper.assertBlockPresent(Blocks.OAK_PLANKS, new BlockPos(3, 2, 2));
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 1500)
    public static void testLarge64CobblestoneEmptyHanded(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        // Protected cobblestone outpost + chest
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.COBBLESTONE);
        helper.setBlock(new BlockPos(3, 2, 2), Blocks.COBBLESTONE);
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.CHEST);

        // Two natural Birch trees for wood (testing cross-species Wooden Pickaxe crafting!)
        for (int tx : new int[]{5, 8}) {
            for (int y = 2; y <= 6; y++) helper.setBlock(new BlockPos(tx, y, 4), Blocks.BIRCH_LOG);
            helper.setBlock(new BlockPos(tx, 7, 4), Blocks.BIRCH_LEAVES);
            helper.setBlock(new BlockPos(tx - 1, 7, 4), Blocks.BIRCH_LEAVES);
            helper.setBlock(new BlockPos(tx + 1, 7, 4), Blocks.BIRCH_LEAVES);
        }

        // Exposed natural stone outcrop (72 blocks in an accessible ridge)
        for (int x = 10; x <= 17; x++) {
            for (int z = 8; z <= 16; z++) {
                helper.setBlock(new BlockPos(x, 2, z), Blocks.STONE);
            }
        }

        // Empty-handed servant -> must chop birch tree, craft pickaxe, upgrade to Stone Pickaxe, mine 64 cobble
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(5, 2, 10), 1, "Servant 1");
        servant.assignTask(ServantTask.gather("minecraft:cobblestone", 64, false, false), true);

        helper.succeedWhen(() -> {
            int cobble = servant.getInventory().countItem(Items.COBBLESTONE);
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "64 cobble order must finish from scratch: status=" + servant.getStatusMessage()
                            + " cobble=" + cobble + " held=" + servant.getMainHandItem().getItem());
            helper.assertTrue(cobble >= 64, "Expected 64 cobblestone, got " + cobble);
            helper.assertTrue(servant.hasToolMatching(s -> s.is(Items.STONE_PICKAXE)),
                    "Servant should automatically upgrade to Stone Pickaxe during large 64 cobble job");
            helper.assertBlockPresent(Blocks.COBBLESTONE, new BlockPos(2, 2, 2));
            helper.assertBlockPresent(Blocks.COBBLESTONE, new BlockPos(3, 2, 2));
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 1600)
    public static void testBuildCropFarm(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(2, 2, 2), 1, "Servant 1");

        FarmBlueprint bp = FarmBlueprints.get(FarmType.CROP_FARM);
        for (Map.Entry<Item, Integer> entry : bp.materialSummary().entrySet()) {
            int amount = entry.getValue() + 16;
            int maxStack = Math.max(1, entry.getKey().getDefaultMaxStackSize());
            int rem = amount;
            while (rem > 0) {
                int chunk = Math.min(maxStack, rem);
                servant.getInventory().insertStack(new ItemStack(entry.getKey(), chunk));
                rem -= chunk;
            }
        }

        BlockPos relOrigin = new BlockPos(4, 2, 4);
        servant.assignTask(ServantTask.buildFarm(FarmType.CROP_FARM, helper.absolutePos(relOrigin), false), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Crop Farm (11x11) must finish completely: status=" + servant.getStatusMessage()
                            + " placed=" + servant.getBlocksPlaced()
                            + " prog=" + servant.getCurrentTask().getProgressCurrent() + "/" + servant.getCurrentTask().getProgressTotal());
            helper.assertBlockPresent(Blocks.CHEST, relOrigin.offset(3, 1, 10));
            helper.assertBlockPresent(Blocks.OAK_FENCE_GATE, relOrigin.offset(5, 1, 10));
            helper.assertBlockPresent(Blocks.WATER, relOrigin.offset(5, 0, 5));
            helper.assertBlockPresent(Blocks.COMPOSTER, relOrigin.offset(5, 1, 5));
            helper.assertBlockPresent(Blocks.FARMLAND, relOrigin.offset(1, 0, 1));
            helper.assertBlockPresent(Blocks.WHEAT, relOrigin.offset(1, 1, 1));
        });
    }

    @GameTest(template = "test_arena", timeoutTicks = 2200)
    public static void testZombieFarmFromRawIngredients(GameTestHelper helper) {
        Player owner = helper.makeMockPlayer(GameType.SURVIVAL);
        ServantEntity servant = spawnServant(helper, owner, new BlockPos(2, 2, 2), 1, "Servant 1");

        // Place unlinked supply chest nearby containing ONLY raw ingredients (no pre-crafted Chest, Slab, Gate, Torches)
        BlockPos relChest = new BlockPos(1, 2, 2);
        helper.setBlock(relChest, Blocks.CHEST);
        BlockPos absChest = helper.absolutePos(relChest);
        for (int i = 0; i < 6; i++) {
            ServantStorageHelper.depositStack(helper.getLevel(), absChest, new ItemStack(Items.COBBLESTONE, 64));
        }
        ServantStorageHelper.depositStack(helper.getLevel(), absChest, new ItemStack(Items.OAK_LOG, 8));
        ServantStorageHelper.depositStack(helper.getLevel(), absChest, new ItemStack(Items.COAL, 4));
        ServantStorageHelper.depositStack(helper.getLevel(), absChest, new ItemStack(Items.HOPPER, 2));
        ServantStorageHelper.depositStack(helper.getLevel(), absChest, new ItemStack(Items.WATER_BUCKET, 2));

        BlockPos relOrigin = new BlockPos(4, 2, 4);
        servant.assignTask(ServantTask.buildFarm(FarmType.ZOMBIE_FARM, helper.absolutePos(relOrigin), true), true);

        helper.succeedWhen(() -> {
            helper.assertTrue(servant.getCurrentTask().getType() == ServantTaskType.IDLE,
                    "Zombie farm from raw unlinked-chest ingredients must finish: status=" + servant.getStatusMessage()
                            + " placed=" + servant.getBlocksPlaced()
                            + " prog=" + servant.getCurrentTask().getProgressCurrent() + "/" + servant.getCurrentTask().getProgressTotal());
            helper.assertBlockPresent(Blocks.CHEST, relOrigin.offset(4, 1, 2));
            helper.assertBlockPresent(Blocks.HOPPER, relOrigin.offset(4, 1, 4));
            helper.assertBlockPresent(Blocks.COBBLESTONE_SLAB, relOrigin.offset(4, 2, 3));
            helper.assertBlockPresent(Blocks.OAK_FENCE_GATE, relOrigin.offset(4, 9, 4));
            helper.assertBlockPresent(Blocks.WATER, relOrigin.offset(1, 9, 4));
            helper.assertBlockPresent(Blocks.COBBLESTONE, relOrigin.offset(4, 12, 4));
        });
    }
}
