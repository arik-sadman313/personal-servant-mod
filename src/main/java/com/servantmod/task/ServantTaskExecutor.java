package com.servantmod.task;

import com.servantmod.entity.ServantEntity;
import com.servantmod.entity.ServantInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Autonomous Servant AI executor (NeoForge 1.21.1):
 * - 80-block tiered resource scanning + 8-direction exploration up to 128 blocks
 * - Strict protection against breaking player bases, log cabins, furniture, or placed cobblestone
 * - Surface-skimming for dirt/sand/gravel (never digs traps under itself) + stepped quarry for stone
 * - Pit-escape recovery & jump-assist on collisions
 * - Survival farm construction that builds available parts immediately and resumes when rare items arrive
 */
public class ServantTaskExecutor {
    private static final int CLOSE_SCAN_RADIUS = 24;
    private static final int WIDE_SCAN_RADIUS = 48;
    private static final int[][] EXPLORE_DIRS = {
            {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
    };

    private final ServantEntity servant;

    private @Nullable BlockPos activeMiningPos;
    private int miningTicks = 0;
    private int miningRequiredTicks = 20;

    private @Nullable BlockPos cachedScanTarget;
    private @Nullable BlockPos lastScanPos;
    private int scanCooldown = 0;
    private int stuckTicks = 0;
    private Vec3 lastCheckVec = Vec3.ZERO;
    private final Map<BlockPos, Long> skippedBlocksUntil = new HashMap<>();

    private int attackCooldown = 0;
    private int smeltTicks = 0;
    private int fuelTicksRemaining = 0;
    private int wanderCooldown = 0;
    private int depositCooldown = 0;
    private int exploreDirIndex = 0;
    private int exploreStepDist = 32;
    private int rarePauseNotifyCooldown = 0;
    private boolean announcedBuildStart = false;

    private @Nullable BlockPos quarryOrigin;
    private @Nullable Integer taskSurfaceY;
    private int noPathTicks = 0;
    private boolean movingThisTick = false;
    private int fishingTicks = 0;
    private @Nullable BlockPos fishingStandPos;
    private @Nullable BlockPos fishingWaterPos;
    private int toolPromptCooldown = 0;

    public ServantTaskExecutor(ServantEntity servant) {
        this.servant = servant;
    }

    public void onTaskChanged() {
        resetMiningProgress();
        cachedScanTarget = null;
        lastScanPos = null;
        scanCooldown = 0;
        stuckTicks = 0;
        noPathTicks = 0;
        movingThisTick = false;
        wanderCooldown = 0;
        rarePauseNotifyCooldown = 0;
        toolPromptCooldown = 0;
        announcedBuildStart = false;
        quarryOrigin = null;
        taskSurfaceY = null;
        fishingTicks = 0;
        fishingStandPos = null;
        fishingWaterPos = null;
        lastCheckVec = servant.position();
    }

    public void tick(ServerLevel level) {
        if (attackCooldown > 0) attackCooldown--;
        if (scanCooldown > 0) scanCooldown--;
        if (wanderCooldown > 0) wanderCooldown--;
        if (depositCooldown > 0) depositCooldown--;
        if (rarePauseNotifyCooldown > 0) rarePauseNotifyCooldown--;
        if (toolPromptCooldown > 0) toolPromptCooldown--;
        movingThisTick = false;

        // Clear scan cooldown immediately if servant travelled >= 12 blocks since last scan
        if (lastScanPos != null && servant.blockPosition().distSqr(lastScanPos) >= 144.0) {
            scanCooldown = 0;
            lastScanPos = null;
        }

        // Jump over 1-block ledges smoothly when navigating
        if (servant.horizontalCollision && !servant.getNavigation().isDone() && servant.onGround()) {
            servant.getJumpControl().jump();
        }

        // Self-defense against immediate attacker
        LivingEntity hurtBy = servant.getLastHurtByMob();
        if (hurtBy != null && hurtBy.isAlive() && !servant.isOwnedBy(hurtBy) && hurtBy.distanceToSqr(servant) < 64.0) {
            if (attackTarget(level, hurtBy)) return;
        }

        ServantTask task = servant.getCurrentTask();
        switch (task.getType()) {
            case IDLE -> executeIdle();
            case FOLLOW -> executeFollow(level);
            case GUARD -> executeGuard(level, task);
            case GATHER_ITEM -> executeGather(level, task);
            case BUILD_FARM -> executeBuildFarm(level, task);
            case WORK_FARM -> executeWorkFarm(level, task);
            case HUNT -> executeHunt(level, task);
            case CLEAR_AREA -> executeClearArea(level, task);
            case DEPOSIT -> executeDeposit(level, task);
        }

        // Track 3D stalls ONLY while genuinely trying to move (never while swinging pickaxe/axe on a block!)
        if (movingThisTick && activeMiningPos == null) {
            if (noPathTicks >= 50) {
                stuckTicks += 40;
                noPathTicks = 0;
            }
            if (servant.tickCount % 20 == 0) {
                Vec3 cur = servant.position();
                if (cur.distanceToSqr(lastCheckVec) < 2.25) {
                    stuckTicks += 20;
                } else {
                    stuckTicks = 0;
                    lastCheckVec = cur;
                }
            }
        } else {
            noPathTicks = 0;
            if (servant.tickCount % 20 == 0) {
                lastCheckVec = servant.position();
                if (activeMiningPos != null) stuckTicks = 0;
            }
        }
    }

    private void executeIdle() {
        resetMiningProgress();
        servant.setStatusMessage("Waiting for orders");
    }

    private void executeFollow(ServerLevel level) {
        Player owner = getOwner(level);
        if (owner == null) {
            servant.setStatusMessage("Waiting for owner to come online");
            return;
        }

        LivingEntity threat = findThreatNear(level, owner.blockPosition(), 12, true, false, "");
        if (threat != null) {
            servant.setStatusMessage("Defending owner from " + threat.getName().getString());
            attackTarget(level, threat);
            return;
        }

        double distSq = servant.distanceToSqr(owner);
        if (distSq > 24.0 * 24.0) {
            teleportNear(level, owner.blockPosition());
        } else if (distSq > 10.0) {
            servant.getNavigation().moveTo(owner, 1.2);
        } else if (distSq < 5.0) {
            servant.getNavigation().stop();
        }
        servant.setStatusMessage("Following " + owner.getName().getString());
    }

    private void executeGuard(ServerLevel level, ServantTask task) {
        BlockPos anchor = task.getTargetPos() != null ? task.getTargetPos() : servant.blockPosition();
        int radius = task.getRadius();

        LivingEntity threat = findThreatNear(level, anchor, radius, task.isAttackHostiles(), task.isAttackNeutrals(), "");
        if (threat != null) {
            servant.setStatusMessage("Guarding: Engaging " + threat.getName().getString());
            boolean aliveBefore = threat.isAlive();
            attackTarget(level, threat);
            if (aliveBefore && !threat.isAlive()) {
                task.setProgressCurrent(task.getProgressCurrent() + 1);
                servant.incrementMobsDefeated();
            }
            return;
        }

        if (servant.blockPosition().distSqr(anchor) > (double) radius * radius) {
            moveNear(anchor, 3.0);
        } else if (wanderCooldown <= 0 && servant.getNavigation().isDone()) {
            BlockPos patrol = anchor.offset(
                    servant.getRandom().nextInt(9) - 4,
                    0,
                    servant.getRandom().nextInt(9) - 4
            );
            servant.getNavigation().moveTo(patrol.getX() + 0.5, patrol.getY(), patrol.getZ() + 0.5, 0.95);
            wanderCooldown = 80;
        }
        servant.setStatusMessage("Guarding [" + anchor.getX() + ", " + anchor.getY() + ", " + anchor.getZ() + "] (" + task.getProgressCurrent() + " cleared)");
    }

    private void executeHunt(ServerLevel level, ServantTask task) {
        BlockPos anchor = task.getTargetPos() != null ? task.getTargetPos()
                : (servant.getWorkPos() != null ? servant.getWorkPos() : servant.blockPosition());
        String entityId = task.getTargetEntityId();

        if (seekNearbyItemDrop(level, null, 14)) {
            servant.setStatusMessage("Collecting hunt drops...");
            return;
        }

        LivingEntity target = findThreatNear(level, anchor, 48, entityId.isEmpty(), !entityId.isEmpty(), entityId);
        if (target != null) {
            servant.setStatusMessage("Hunting " + target.getName().getString() +
                    (task.getTargetCount() > 0 ? " (" + task.getProgressCurrent() + "/" + task.getTargetCount() + ")" : ""));
            boolean aliveBefore = target.isAlive();
            attackTarget(level, target);
            if (aliveBefore && !target.isAlive()) {
                servant.incrementMobsDefeated();
                task.setProgressCurrent(task.getProgressCurrent() + 1);
                if (task.getTargetCount() > 0 && task.getProgressCurrent() >= task.getTargetCount()) {
                    if (task.isDeliverToOwner()) {
                        deliverAllToOwner(level, null);
                    }
                    servant.advanceQueue();
                }
            }
            return;
        }

        exploreNextSector(level, anchor);
        servant.setStatusMessage("Searching for " + (entityId.isEmpty() ? "hostile mobs" : entityId.replace("minecraft:", "")));
    }

    private enum ToolReadyState {
        READY,
        ACQUIRING,
        UNOBTAINABLE
    }

    private void executeGather(ServerLevel level, ServantTask task) {
        boolean genericFishOrder = "fish".equalsIgnoreCase(task.getTargetItemId())
                || "any_fish".equalsIgnoreCase(task.getTargetItemId());
        boolean genericLogsOrder = "logs".equalsIgnoreCase(task.getTargetItemId())
                || "wood".equalsIgnoreCase(task.getTargetItemId())
                || "log".equalsIgnoreCase(task.getTargetItemId());
        Item targetItem = resolveTaskItem(task.getTargetItemId());
        if (targetItem == Items.AIR) {
            servant.setStatusMessage("Unknown item: " + task.getTargetItemId());
            servant.advanceQueue();
            return;
        }

        // Escape immediately if stuck in a pit/hole or marooned atop a steep cliff
        if (stuckTicks >= 80 && (tryEscapePit(level) || tryDescendHighGround(level))) {
            servant.setStatusMessage("Repositioning from terrain...");
            return;
        }

        ServantInventory inv = servant.getInventory();
        int targetCount = task.getTargetCount();
        int haveCount = genericFishOrder ? countRawFish(inv)
                : (genericLogsOrder ? countAllLogs(inv) : countOwnedForGoal(inv, targetItem));
        if (targetCount > 0) {
            task.setProgressTotal(targetCount);
            task.setProgressCurrent(Math.min(haveCount, targetCount));
            if (haveCount >= targetCount) {
                if (task.isDeliverToOwner()) {
                    deliverAllToOwner(level, (genericFishOrder || genericLogsOrder) ? null : targetItem, genericFishOrder, genericLogsOrder);
                } else if (task.isDepositToChest()) {
                    servant.pushInterruptTask(ServantTask.deposit(servant.getStoragePos()));
                    servant.advanceQueue();
                    return;
                }
                servant.advanceQueue();
                return;
            }
        } else {
            task.setProgressCurrent(haveCount);
            task.setProgressTotal(0);
            if (inv.countMatching(s -> !s.isEmpty()) > 0 && isInventoryNearlyFull() && servant.getStoragePos() != null) {
                servant.pushInterruptTask(ServantTask.deposit(servant.getStoragePos()));
                return;
            }
        }

        // Ensure inventory does not deadlock on incidental junk before targetCount is reached
        if (!inv.hasSpaceFor(new ItemStack(targetItem, 1))) {
            clearOneJunkSlot(level, inv, targetItem, genericLogsOrder);
        }

        String itemName = genericFishOrder ? "Fish"
                : (genericLogsOrder ? "Logs" : targetItem.getDescription().getString());
        String prog = targetCount > 0 ? " (" + haveCount + "/" + targetCount + ")" : " (" + haveCount + " held)";

        // 1. Pick up matching dropped items nearby ONLY if inventory has room
        Predicate<ItemStack> dropMatcher = genericFishOrder ? s -> isRawFishItem(s.getItem())
                : (genericLogsOrder ? s -> s.is(ItemTags.LOGS) : s -> s.is(targetItem));
        if (seekMatchingItemDrop(level, dropMatcher, 20)) {
            servant.setStatusMessage("Picking up " + itemName + prog);
            return;
        }

        // 2. Check LINKED storage chest first before crafting or gathering
        if (!task.isDepositToChest()) {
            BlockPos linkedChest = servant.getStoragePos();
            if (linkedChest != null
                    && !isRecentlySkipped(linkedChest, level.getGameTime())
                    && ServantStorageHelper.isStorageBlock(level, linkedChest)
                    && ServantStorageHelper.countMatchingInStorage(level, linkedChest, dropMatcher) > 0) {
                if (moveNear(linkedChest, 3.2)) {
                    int neededNow = targetCount > 0 ? Math.max(1, targetCount - haveCount) : 16;
                    int pulled = ServantStorageHelper.withdrawInto(level, linkedChest, dropMatcher, neededNow, inv);
                    if (pulled > 0) return;
                } else {
                    if (stuckTicks >= 80) {
                        skippedBlocksUntil.put(linkedChest, level.getGameTime() + 400);
                        stuckTicks = 0;
                    } else {
                        servant.setStatusMessage("Walking to linked chest for " + itemName);
                        return;
                    }
                }
            }
        }

        // 3. Fishing with a Fishing Rod (or live water fish fallback) for fish requests
        if (genericFishOrder || isRawFishItem(targetItem)) {
            if (tryFishStep(level, itemName, prog)) {
                return;
            }
        }

        // 4. Try crafting directly from current inventory or any nearby chest
        int needed = targetCount > 0 ? Math.max(1, targetCount - haveCount) : 16;
        if (!genericLogsOrder) {
            int crafted = ServantRecipeHelper.tryCraftItem(level, inv, findAnyAvailableStorage(level), targetItem, needed, ServantRecipeHelper.newVisitedSet());
            if (crafted > 0) {
                servant.incrementItemsCollected(crafted);
                servant.swing(InteractionHand.MAIN_HAND);
                servant.setStatusMessage("Crafted " + crafted + "x " + itemName + prog);
                return;
            }
        }

        // 5. Try smelting if recipe exists and servant has input + fuel
        Optional<SmeltingRecipe> smeltOpt = ServantRecipeHelper.findSmeltingRecipe(level, targetItem);
        if (!genericLogsOrder && smeltOpt.isPresent()) {
            if (trySmeltStep(level, inv, smeltOpt.get(), targetItem)) {
                servant.setStatusMessage("Smelting " + itemName + prog);
                return;
            }
            if ((targetItem == Items.COOKED_COD || targetItem == Items.COOKED_SALMON)
                    && inv.countItem(Items.COD) <= 0 && inv.countItem(Items.SALMON) <= 0) {
                if (tryFishStep(level, "Fish for smelting", prog)) {
                    return;
                }
            }
        }

        // 6. Ensure required tool exists (equip / chest / craft) BEFORE mining blocks that require tools
        BlockState requiredBlock = sampleRequiredToolBlock(targetItem);
        if (requiredBlock != null && requiredBlock.requiresCorrectToolForDrops()) {
            ToolReadyState toolReady = ensureToolForSample(level, requiredBlock, targetItem, targetCount, haveCount);
            if (toolReady == ToolReadyState.ACQUIRING) {
                servant.setStatusMessage("Preparing Pickaxe for " + itemName + prog);
                return;
            }
            if (toolReady == ToolReadyState.UNOBTAINABLE) {
                if (toolPromptCooldown <= 0) {
                    String hint = "Need a proper Pickaxe (put one in my backpack or chest) to mine " + itemName + "!";
                    servant.notifyOwner(hint);
                    toolPromptCooldown = 360;
                }
                servant.setStatusMessage("Need Pickaxe to mine " + itemName);
                exploreNextSector(level, getExploreAnchor());
                return;
            }
        } else {
            maybeGrabUsefulToolFromChest(level, genericLogsOrder ? Items.OAK_LOG : targetItem);
            boolean craftingLogAxe = (genericLogsOrder || targetItem == Items.OAK_LOG
                    || targetItem == Items.BIRCH_LOG || targetItem == Items.SPRUCE_LOG)
                    && (targetCount == 0 || targetCount >= 16)
                    && countAllLogs(inv) >= 2
                    && !servant.hasToolMatching(s -> s.is(ItemTags.AXES));
            if (craftingLogAxe) {
                int axeCrafted = ServantRecipeHelper.tryCraftItem(level, inv, findAnyAvailableStorage(level),
                        Items.WOODEN_AXE, 1, ServantRecipeHelper.newVisitedSet());
                if (axeCrafted > 0) {
                    servant.equipBestToolFor(Blocks.OAK_LOG.defaultBlockState(), false);
                }
            }
        }

        // 7. Mine/harvest safe natural world blocks that yield this item
        if (genericLogsOrder) {
            if (tryMineResourceForLogs(level)) {
                servant.setStatusMessage("Gathering " + itemName + prog);
                return;
            }
        } else if (!isProtectedUtilityItem(targetItem) && tryMineResourceForItem(level, targetItem)) {
            servant.setStatusMessage("Gathering " + itemName + prog);
            return;
        }

        // 8. Water bucket refill from water source
        if (targetItem == Items.WATER_BUCKET && inv.countItem(Items.BUCKET) > 0) {
            if (tryRefillWaterBucket(level)) {
                servant.setStatusMessage("Filling Water Bucket" + prog);
                return;
            }
        }

        // 9. Fallback for Coal/Charcoal/Torches -> smelt ANY natural logs into Charcoal when Coal Ore isn't nearby
        if (targetItem == Items.COAL || targetItem == Items.CHARCOAL || targetItem == Items.TORCH) {
            BlockPos charcoalChest = findStorageWithItem(level, Items.CHARCOAL);
            if (charcoalChest != null) {
                if (moveNear(charcoalChest, 3.2)) {
                    ServantStorageHelper.withdrawInto(level, charcoalChest, s -> s.is(Items.CHARCOAL), 8, inv);
                } else {
                    servant.setStatusMessage("Walking to chest for Charcoal");
                }
                return;
            }
            if (inv.countItem(Items.CHARCOAL) <= 0) {
                int logCount = countAllLogs(inv);
                int plankCount = inv.countMatching(s -> s.is(ItemTags.PLANKS));
                if (logCount >= 2 || (logCount >= 1 && (plankCount > 0 || fuelTicksRemaining > 0))) {
                    Optional<SmeltingRecipe> charcoalSmelt = ServantRecipeHelper.findSmeltingRecipe(level, Items.CHARCOAL);
                    if (charcoalSmelt.isPresent() && trySmeltStep(level, inv, charcoalSmelt.get(), Items.CHARCOAL)) {
                        servant.setStatusMessage("Making Charcoal for fuel/torches" + prog);
                        return;
                    }
                } else if (tryMineResourceForLogs(level)) {
                    servant.setStatusMessage("Chopping logs for Charcoal" + prog);
                    return;
                }
            }
        }

        // 10. If craftable/smeltable, find missing raw ingredient and acquire it
        Item rawMissing = genericLogsOrder ? null : ServantRecipeHelper.findMissingRawMaterialForCraftOrSmelt(
                level, inv, findAnyAvailableStorage(level), targetItem, ServantRecipeHelper.newVisitedSet());
        if (rawMissing != null && rawMissing != targetItem) {
            boolean needAnyLog = (rawMissing == Items.OAK_LOG)
                    && (targetItem != Items.OAK_FENCE_GATE && targetItem != Items.OAK_DOOR
                            && targetItem != Items.OAK_FENCE && targetItem != Items.OAK_SLAB
                            && targetItem != Items.OAK_TRAPDOOR && targetItem != Items.OAK_PLANKS);
            BlockPos chest = needAnyLog
                    ? findStorageWithMatching(level, s -> s.is(ItemTags.LOGS))
                    : findStorageWithItem(level, rawMissing);
            if (chest != null) {
                if (moveNear(chest, 3.2)) {
                    Predicate<ItemStack> pullMatch = needAnyLog ? s -> s.is(ItemTags.LOGS) : s -> s.is(rawMissing);
                    int pulled = ServantStorageHelper.withdrawInto(level, chest, pullMatch, 16, inv);
                    if (pulled > 0) return;
                } else {
                    servant.setStatusMessage("Fetching " + rawMissing.getDescription().getString() + " for " + itemName);
                    return;
                }
            }
            if (needAnyLog && tryMineResourceForLogs(level)) {
                servant.setStatusMessage("Chopping trees for " + itemName);
                return;
            }
            BlockState rawSample = sampleRequiredToolBlock(rawMissing);
            if (rawSample != null && rawSample.requiresCorrectToolForDrops()) {
                ToolReadyState rawTool = ensureToolForSample(level, rawSample, rawMissing, needed, inv.countItem(rawMissing));
                if (rawTool == ToolReadyState.ACQUIRING) {
                    servant.setStatusMessage("Preparing Pickaxe for " + rawMissing.getDescription().getString());
                    return;
                }
            }
            if (rawToolOk(rawSample) && tryMineResourceForItem(level, rawMissing)) {
                servant.setStatusMessage("Mining " + rawMissing.getDescription().getString() + " for " + itemName);
                return;
            }
            if (rawMissing == Items.COBBLESTONE && rawToolOk(Blocks.STONE.defaultBlockState()) && tryQuarryStoneStep(level)) {
                servant.setStatusMessage("Quarrying stone for " + itemName);
                return;
            }
            String rawDropMob = mobForDropItem(rawMissing);
            if (!rawDropMob.isEmpty() && tryHuntMobForDrop(level, rawDropMob)) {
                servant.setStatusMessage("Hunting for " + rawMissing.getDescription().getString());
                return;
            }
        }

        // 11. For cobblestone, open a safe stepped quarry if no stone cliffs are exposed on surface
        if (targetItem == Items.COBBLESTONE && rawToolOk(Blocks.STONE.defaultBlockState()) && tryQuarryStoneStep(level)) {
            servant.setStatusMessage("Quarrying cobblestone" + prog);
            return;
        }

        // 12. Mob drop hunting
        String mobId = mobForDropItem(targetItem);
        if (!mobId.isEmpty() && tryHuntMobForDrop(level, mobId)) {
            servant.setStatusMessage("Hunting for " + itemName + prog);
            return;
        }

        // 13. Systematic wide exploration across 8 sectors along surface terrain
        exploreNextSector(level, getExploreAnchor());
        servant.setStatusMessage("Searching for " + itemName + prog);
    }

    private void executeBuildFarm(ServerLevel level, ServantTask task) {
        FarmBlueprint bp = FarmBlueprints.get(task.getFarmType());
        BlockPos origin = task.getTargetPos() != null ? task.getTargetPos() : servant.blockPosition();
        List<FarmBlueprint.Step> steps = bp.steps();
        int total = steps.size();
        task.setProgressTotal(total);

        if (!announcedBuildStart) {
            announcedBuildStart = true;
            servant.notifyOwner("Starting " + task.getFarmType().displayName() + " at [" + origin.getX() + ", " + origin.getY() + ", " + origin.getZ() + "].");
        }

        if (stuckTicks >= 80 && (tryEscapePit(level) || tryDescendHighGround(level))) {
            servant.setStatusMessage("Repositioning to build " + task.getFarmType().displayName());
            return;
        }

        int completed = 0;
        FarmBlueprint.Step nextBuildable = null;
        FarmBlueprint.Step firstBlockedByMissing = null;
        Set<Item> missingRareItems = new HashSet<>();
        Map<Item, Boolean> materialReadyCache = new HashMap<>();
        ServantInventory inv = servant.getInventory();

        for (int i = 0; i < total; i++) {
            FarmBlueprint.Step s = steps.get(i);
            BlockPos worldPos = origin.offset(s.offset());
            if (isStepComplete(level, worldPos, s.state())) {
                completed++;
                continue;
            }
            if (s.state().isAir()) {
                if (nextBuildable == null) nextBuildable = s;
                continue;
            }

            Item needed = FarmBlueprint.itemForBlockState(s.state());
            boolean available = materialReadyCache.computeIfAbsent(needed,
                    k -> hasMaterialOrCanQuickFetch(level, inv, k, task.isAutoGatherMaterials()));
            if (available) {
                if (nextBuildable == null) {
                    nextBuildable = s;
                }
            } else {
                missingRareItems.add(needed);
                if (firstBlockedByMissing == null) {
                    firstBlockedByMissing = s;
                }
            }
        }

        task.setProgressCurrent(completed);
        int pct = total == 0 ? 100 : (completed * 100) / total;

        if (completed >= total) {
            servant.setWorkPos(origin.offset(bp.workStandOffset()));
            if (servant.getStoragePos() == null) {
                BlockPos builtChest = origin.offset(bp.defaultChestOffset());
                if (ServantStorageHelper.isStorageBlock(level, builtChest)) {
                    servant.setStoragePos(builtChest);
                }
            }
            servant.notifyOwner("Finished building " + task.getFarmType().displayName() + " at [" + origin.getX() + ", " + origin.getY() + ", " + origin.getZ() + "]!");
            servant.advanceQueue();
            return;
        }

        // If no step is immediately buildable/gatherable right now, try the first blocked step or pause cleanly with clear message
        FarmBlueprint.Step step = nextBuildable != null ? nextBuildable : firstBlockedByMissing;
        if (step == null) return;

        BlockPos targetPos = origin.offset(step.offset());
        BlockState existing = level.getBlockState(targetPos);
        BlockState desired = step.state();

        if (servant.blockPosition().equals(targetPos) || servant.blockPosition().above().equals(targetPos)) {
            BlockPos stepAside = targetPos.offset(2, 0, 2);
            servant.getNavigation().moveTo(stepAside.getX() + 0.5, stepAside.getY(), stepAside.getZ() + 0.5, 1.15);
        }

        if (desired.isAir()) {
            if (!existing.isAir() && existing.getDestroySpeed(level, targetPos) >= 0) {
                if (moveNearHorizontal(targetPos, origin.getY(), 6.5)) {
                    mineBlockTick(level, targetPos);
                }
                servant.setStatusMessage("Building " + task.getFarmType().displayName() + " (" + pct + "%): Clearing space");
                return;
            }
        } else if (!existing.isAir() && !existing.canBeReplaced() && existing.getBlock() != desired.getBlock()) {
            if (existing.getDestroySpeed(level, targetPos) >= 0) {
                if (moveNearHorizontal(targetPos, origin.getY(), 6.5)) {
                    mineBlockTick(level, targetPos);
                }
                servant.setStatusMessage("Building " + task.getFarmType().displayName() + " (" + pct + "%): Clearing block");
                return;
            }
        }

        Item neededItem = FarmBlueprint.itemForBlockState(desired);
        if (neededItem != Items.AIR && inv.countItem(neededItem) <= 0) {
            // Pull from linked chest OR any nearby chest within 16 blocks BEFORE trying to refill buckets
            BlockPos chest = findStorageWithItem(level, neededItem);
            if (chest != null) {
                if (moveNear(chest, 3.2)) {
                    int want = neededItem == Items.WATER_BUCKET ? 2 : (neededItem == Items.LAVA_BUCKET ? 1 : 64);
                    ServantStorageHelper.withdrawInto(level, chest, s -> s.is(neededItem), want, inv);
                } else if (stuckTicks >= 80) {
                    skippedBlocksUntil.put(chest, level.getGameTime() + 400);
                    stuckTicks = 0;
                    noPathTicks = 0;
                } else {
                    servant.setStatusMessage("Fetching " + neededItem.getDescription().getString() + " from chest (" + pct + "%)");
                    return;
                }
                return;
            }

            if (neededItem == Items.WATER_BUCKET && inv.countItem(Items.BUCKET) > 0 && tryRefillWaterBucket(level)) {
                servant.setStatusMessage("Refilling Water Bucket for " + task.getFarmType().displayName());
                return;
            }

            int remainingNeeded = countRemainingNeededForBlueprint(level, origin, bp, neededItem);
            int craftWanted = Math.min(16, Math.max(1, remainingNeeded));
            int crafted = ServantRecipeHelper.tryCraftItem(level, inv, findAnyAvailableStorage(level), neededItem, craftWanted, ServantRecipeHelper.newVisitedSet());
            if (crafted > 0) {
                servant.setStatusMessage("Crafted " + neededItem.getDescription().getString() + " (" + pct + "%)");
                return;
            }

            if (task.isAutoGatherMaterials() && isDirectlyGatherableOnSurface(level, neededItem)) {
                int remainingCount = countRemainingNeededForBlueprint(level, origin, bp, neededItem);
                int batch = Math.min(64, Math.max(1, remainingCount));
                String gatherKey = (neededItem == Items.CHEST || neededItem == Items.LADDER)
                        ? BuiltInRegistries.ITEM.getKey(neededItem).toString()
                        : BuiltInRegistries.ITEM.getKey(neededItem).toString();
                ServantTask gatherSub = ServantTask.gather(gatherKey, batch, false, false);
                servant.pushInterruptTask(gatherSub);
                servant.setStatusMessage("Gathering " + batch + "x " + neededItem.getDescription().getString() + " for farm");
                return;
            }

            // Format clear missing item list so player knows exactly what to drop in chest/backpack
            String missingNames = formatMissingSet(missingRareItems.isEmpty() ? Set.of(neededItem) : missingRareItems);
            servant.setStatusMessage("Paused (" + pct + "%): Need " + missingNames);
            if (rarePauseNotifyCooldown <= 0) {
                servant.notifyOwner(task.getFarmType().displayName() + " is " + pct + "% built — missing: " + missingNames + ". Place them in my backpack or a nearby chest!");
                rarePauseNotifyCooldown = 400; // Repeat reminder at most every 20 seconds
            }
            return;
        }

        double buildReach = targetPos.getY() >= origin.getY() + 3 ? 8.5 : 7.0;
        if (!moveNearHorizontal(targetPos, origin.getY(), buildReach)) {
            servant.setStatusMessage("Building " + task.getFarmType().displayName() + " (" + pct + "%): Moving");
            return;
        }

        if (neededItem == Items.WATER_BUCKET) {
            if (inv.countItem(Items.WATER_BUCKET) < 2) {
                if (!inv.consumeItem(Items.WATER_BUCKET, 1)) return;
                inv.insertStack(new ItemStack(Items.BUCKET, 1));
            }
        } else if (neededItem == Items.LAVA_BUCKET) {
            if (inv.consumeItem(Items.LAVA_BUCKET, 1)) {
                inv.insertStack(new ItemStack(Items.BUCKET, 1));
            } else {
                return;
            }
        } else if (neededItem != Items.AIR) {
            if (!inv.consumeItem(neededItem, 1)) return;
        }

        level.setBlock(targetPos, desired, Block.UPDATE_ALL);
        SoundType sound = desired.getSoundType(level, targetPos, servant);
        level.playSound(null, targetPos, sound.getPlaceSound(), SoundSource.BLOCKS, 0.8f, 1.0f);
        servant.swing(InteractionHand.MAIN_HAND);
        servant.getLookControl().setLookAt(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);
        servant.incrementBlocksPlaced();
        task.setProgressCurrent(completed + 1);
        servant.setStatusMessage("Building " + task.getFarmType().displayName() + " (" + (completed + 1) + "/" + total + ", " + (((completed + 1) * 100) / total) + "%)");
    }

    private void executeWorkFarm(ServerLevel level, ServantTask task) {
        BlockPos anchor = task.getTargetPos() != null ? task.getTargetPos()
                : (servant.getWorkPos() != null ? servant.getWorkPos() : servant.blockPosition());
        int radius = task.getRadius();

        if (isInventoryNearlyFull() && depositCooldown <= 0) {
            BlockPos chest = findAnyAvailableStorage(level);
            if (chest != null) {
                servant.pushInterruptTask(ServantTask.deposit(chest));
                depositCooldown = 100;
                return;
            }
        }

        if (seekNearbyItemDrop(level, null, Math.min(16, radius))) {
            servant.setStatusMessage("Working Farm: Collecting drops");
            return;
        }

        LivingEntity farmMob = findThreatNear(level, anchor, Math.min(14, radius), true, false, "");
        if (farmMob != null) {
            servant.setStatusMessage("Working Farm: Clearing " + farmMob.getName().getString());
            boolean aliveBefore = farmMob.isAlive();
            attackTarget(level, farmMob);
            if (aliveBefore && !farmMob.isAlive()) {
                servant.incrementMobsDefeated();
                task.setProgressCurrent(task.getProgressCurrent() + 1);
            }
            return;
        }

        BlockPos cropPos = findNearestBlock(level, anchor, radius, 4, state ->
                state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state));
        if (cropPos != null) {
            if (moveNear(cropPos, 3.2)) {
                BlockState oldState = level.getBlockState(cropPos);
                if (mineBlockTick(level, cropPos)) {
                    Item seed = FarmBlueprint.itemForBlockState(oldState.getBlock().defaultBlockState());
                    if (seed != Items.AIR && servant.getInventory().consumeItem(seed, 1)) {
                        level.setBlock(cropPos, oldState.getBlock().defaultBlockState(), Block.UPDATE_ALL);
                    }
                    task.setProgressCurrent(task.getProgressCurrent() + 1);
                }
            }
            servant.setStatusMessage("Working Farm: Harvesting crops (" + task.getProgressCurrent() + ")");
            return;
        }

        BlockPos canePos = findNearestPos(level, anchor, radius, 4, pos -> {
            BlockState s = level.getBlockState(pos);
            return s.is(Blocks.SUGAR_CANE) && level.getBlockState(pos.below()).is(Blocks.SUGAR_CANE);
        });
        if (canePos != null) {
            if (moveNear(canePos, 3.2)) {
                if (mineBlockTick(level, canePos)) {
                    task.setProgressCurrent(task.getProgressCurrent() + 1);
                }
            }
            servant.setStatusMessage("Working Farm: Harvesting sugar cane");
            return;
        }

        BlockPos logPos = findNearestBlock(level, anchor, radius, 10, state -> state.is(BlockTags.LOGS));
        if (logPos != null) {
            if (moveNear(logPos, 3.6)) {
                if (mineBlockTick(level, logPos)) {
                    task.setProgressCurrent(task.getProgressCurrent() + 1);
                }
            }
            servant.setStatusMessage("Working Farm: Chopping farm trees");
            return;
        }

        if (servant.getInventory().countItem(Items.OAK_SAPLING) > 0) {
            BlockPos emptyPad = findNearestPos(level, anchor, Math.min(12, radius), 3, pos -> {
                BlockState here = level.getBlockState(pos);
                BlockState below = level.getBlockState(pos.below());
                return here.isAir() && below.is(Blocks.DIRT) && !level.getBlockState(pos.below().north()).is(Blocks.WATER);
            });
            if (emptyPad != null && moveNear(emptyPad, 3.5)) {
                if (servant.getInventory().consumeItem(Items.OAK_SAPLING, 1)) {
                    level.setBlock(emptyPad, Blocks.OAK_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
                    servant.swing(InteractionHand.MAIN_HAND);
                }
                return;
            }
        }

        BlockPos genCobble = findNearestPos(level, anchor, Math.min(12, radius), 4, pos -> {
            BlockState s = level.getBlockState(pos);
            if (!s.is(Blocks.COBBLESTONE) && !s.is(Blocks.STONE) && !s.is(Blocks.BASALT)) return false;
            return level.getBlockState(pos.below()).is(Blocks.HOPPER);
        });
        if (genCobble != null) {
            if (moveNear(genCobble, 3.4)) {
                if (mineBlockTick(level, genCobble)) {
                    task.setProgressCurrent(task.getProgressCurrent() + 1);
                }
            }
            servant.setStatusMessage("Working Block Farm: Mining (" + task.getProgressCurrent() + " mined)");
            return;
        }

        if (servant.blockPosition().distSqr(anchor) > 16.0) {
            moveNear(anchor, 3.0);
        }
        servant.setStatusMessage("Working Farm: Monitoring (" + task.getProgressCurrent() + " actions)");
    }

    private void executeClearArea(ServerLevel level, ServantTask task) {
        BlockPos origin = task.getTargetPos() != null ? task.getTargetPos() : servant.blockPosition();
        int r = Math.min(12, task.getRadius());
        BlockPos nextClear = null;
        int remaining = 0;
        int totalClear = 0;

        for (int y = 4; y >= 0; y--) {
            for (int x = -r; x <= r; x++) {
                for (int z = -r; z <= r; z++) {
                    totalClear++;
                    BlockPos p = origin.offset(x, y, z);
                    BlockState s = level.getBlockState(p);
                    if (!s.isAir() && s.getDestroySpeed(level, p) >= 0 && !ServantStorageHelper.isStorageBlock(level, p)) {
                        remaining++;
                        if (nextClear == null) nextClear = p;
                    }
                }
            }
        }
        task.setProgressTotal(totalClear);
        task.setProgressCurrent(Math.max(0, totalClear - remaining));

        if (nextClear == null) {
            servant.notifyOwner("Finished clearing area at [" + origin.getX() + ", " + origin.getY() + ", " + origin.getZ() + "]");
            servant.advanceQueue();
            return;
        }

        if (moveNear(nextClear, 3.6)) {
            mineBlockTick(level, nextClear);
        }
        servant.setStatusMessage("Clearing Area (" + task.getProgressCurrent() + "/" + totalClear + ")");
    }

    private void executeDeposit(ServerLevel level, ServantTask task) {
        BlockPos chest = task.getTargetPos() != null ? task.getTargetPos() : findAnyAvailableStorage(level);
        if (chest == null || !ServantStorageHelper.isStorageBlock(level, chest)) {
            servant.setStatusMessage("No storage chest linked or found nearby");
            servant.advanceQueue();
            return;
        }

        if (!moveNear(chest, 3.2)) {
            servant.setStatusMessage("Walking to chest to deposit items");
            return;
        }

        ServantInventory inv = servant.getInventory();
        int deposited = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty() || isEssentialToolOrFood(stack)) continue;
            int moved = ServantStorageHelper.depositStack(level, chest, stack);
            if (stack.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
            deposited += moved;
        }
        inv.setChanged();
        servant.swing(InteractionHand.MAIN_HAND);
        servant.setStatusMessage("Deposited " + deposited + " items into chest");
        servant.advanceQueue();
    }

    private boolean isEssentialToolOrFood(ItemStack stack) {
        return stack.is(ItemTags.PICKAXES)
                || stack.is(ItemTags.AXES)
                || stack.is(ItemTags.SHOVELS)
                || stack.is(ItemTags.SWORDS)
                || stack.is(ItemTags.HOES)
                || stack.is(Items.FISHING_ROD)
                || stack.is(Items.SHEARS)
                || stack.is(Items.BOW)
                || stack.is(Items.CROSSBOW)
                || stack.is(Items.BREAD)
                || stack.is(Items.COOKED_BEEF)
                || stack.is(Items.COOKED_COD)
                || stack.is(Items.COOKED_SALMON);
    }

    private boolean tryMineResourceForLogs(ServerLevel level) {
        return tryMineMatchingBlock(level, state -> state.is(BlockTags.LOGS), Items.OAK_LOG, true);
    }

    private boolean tryMineResourceForItem(ServerLevel level, Item targetItem) {
        boolean isTreeTarget = (targetItem == Items.OAK_LOG || targetItem == Items.BIRCH_LOG
                || targetItem == Items.SPRUCE_LOG || targetItem == Items.JUNGLE_LOG
                || targetItem == Items.ACACIA_LOG || targetItem == Items.DARK_OAK_LOG
                || targetItem == Items.MANGROVE_LOG || targetItem == Items.CHERRY_LOG);
        return tryMineMatchingBlock(level, state -> isBlockSourceForItem(state, targetItem), targetItem, isTreeTarget);
    }

    private boolean tryMineMatchingBlock(
            ServerLevel level,
            Predicate<BlockState> blockMatcher,
            Item safetySampleItem,
            boolean isTreeHarvest
    ) {
        if (cachedScanTarget != null) {
            BlockState cachedState = level.getBlockState(cachedScanTarget);
            if (!blockMatcher.test(cachedState)
                    || !isSafeTargetPosition(level, cachedScanTarget, safetySampleItem)
                    || isRecentlySkipped(cachedScanTarget, level.getGameTime())) {
                cachedScanTarget = null;
            }
        }
        if (cachedScanTarget == null && scanCooldown <= 0) {
            BlockPos center = servant.blockPosition();
            lastScanPos = center.immutable();
            if (isSurfaceSoilItem(safetySampleItem) && taskSurfaceY == null) {
                taskSurfaceY = center.getY() - 1;
            }
            final int[] pathChecks = {0};
            Predicate<BlockPos> reachableSafe = pos -> {
                if (isRecentlySkipped(pos, level.getGameTime())) return false;
                if (!isSafeTargetPosition(level, pos, safetySampleItem)) return false;
                if (pathChecks[0] < 16) {
                    pathChecks[0]++;
                    return isReachableForWork(pos, isTreeHarvest ? 4.5 : 3.6);
                }
                return false;
            };

            if (isSurfaceSoilItem(safetySampleItem) && taskSurfaceY != null) {
                final int topY = taskSurfaceY;
                cachedScanTarget = findNearestBlock(level, center, CLOSE_SCAN_RADIUS, 16,
                        blockMatcher,
                        pos -> pos.getY() >= topY && reachableSafe.test(pos));
                if (cachedScanTarget == null) {
                    pathChecks[0] = 0;
                    cachedScanTarget = findNearestBlockRange(level, center, CLOSE_SCAN_RADIUS + 1, WIDE_SCAN_RADIUS, 16,
                            blockMatcher,
                            pos -> pos.getY() >= topY && reachableSafe.test(pos));
                }
                if (cachedScanTarget == null) {
                    pathChecks[0] = 0;
                    cachedScanTarget = findNearestBlock(level, center, WIDE_SCAN_RADIUS, 12,
                            blockMatcher,
                            pos -> pos.getY() >= topY - 2 && reachableSafe.test(pos));
                }
                scanCooldown = cachedScanTarget == null ? 30 : 6;
            } else {
                // Tier 1: Fast close scan (0..24 blocks)
                cachedScanTarget = findNearestBlock(level, center, CLOSE_SCAN_RADIUS, 16,
                        blockMatcher,
                        reachableSafe);
                // Tier 2: Fast wide scan (25..48 blocks)
                if (cachedScanTarget == null) {
                    pathChecks[0] = 0;
                    cachedScanTarget = findNearestBlockRange(level, center, CLOSE_SCAN_RADIUS + 1, WIDE_SCAN_RADIUS, 16,
                            blockMatcher,
                            reachableSafe);
                    scanCooldown = cachedScanTarget == null ? 30 : 8;
                } else {
                    scanCooldown = 6;
                }
            }
            if (cachedScanTarget != null && isTreeHarvest) {
                cachedScanTarget = normalizeLowestTreeLog(level, cachedScanTarget, blockMatcher);
            }
        }

        if (cachedScanTarget == null) return false;

        if (stuckTicks >= 80) {
            skippedBlocksUntil.put(cachedScanTarget, level.getGameTime() + 500);
            cachedScanTarget = null;
            stuckTicks = 0;
            noPathTicks = 0;
            resetMiningProgress();
            return false;
        }

        double reach = isTreeHarvest ? 4.4 : 3.6;
        if (moveNear(cachedScanTarget, reach)) {
            BlockState targetState = level.getBlockState(cachedScanTarget);
            if (targetState.requiresCorrectToolForDrops()
                    && !servant.hasToolMatching(s -> s.isCorrectToolForDrops(targetState))) {
                cachedScanTarget = null;
                return false;
            }
            if (mineBlockTick(level, cachedScanTarget)) {
                cachedScanTarget = null;
            }
        }
        return true;
    }

    /**
     * Redirects high canopy/trunk log hits downward to the lowest reachable matching trunk log so trees fell bottom-up.
     */
    private BlockPos normalizeLowestTreeLog(ServerLevel level, BlockPos hit, Predicate<BlockState> blockMatcher) {
        BlockPos cur = hit;
        for (int steps = 0; steps < 10; steps++) {
            BlockPos below = cur.below();
            BlockState belowState = level.getBlockState(below);
            if (blockMatcher.test(belowState)
                    && !isRecentlySkipped(below, level.getGameTime())
                    && !ServantProtectionHelper.isProtectedPlayerStructure(level, below)
                    && !ServantProtectionHelper.hasImportantBlockAbove(level, below)) {
                cur = below;
            } else {
                break;
            }
        }
        return cur;
    }

    /**
     * Ensures mining never destroys player buildings/furniture and never digs pits directly under the servant.
     */
    private boolean isSafeTargetPosition(ServerLevel level, BlockPos pos, Item targetItem) {
        BlockPos sPos = servant.blockPosition();
        // Never dig straight below own feet
        if (pos.getX() == sPos.getX() && pos.getZ() == sPos.getZ() && pos.getY() < sPos.getY()) {
            return false;
        }
        // Never undermine chests, doors, crops, rails, or structures above
        if (ServantProtectionHelper.hasImportantBlockAbove(level, pos)) {
            return false;
        }
        // Never break player buildings, log cabins, or furniture
        if (ServantProtectionHelper.isProtectedPlayerStructure(level, pos)) {
            return false;
        }
        // Logs MUST belong to a real natural tree with non-persistent leaves
        BlockState state = level.getBlockState(pos);
        if (state.is(BlockTags.LOGS)) {
            return ServantProtectionHelper.isNaturalTreeLog(level, pos);
        }
        // Surface bulk terrain (dirt, sand, gravel): skim wide open surface crust instead of digging deep pit traps
        if (isSurfaceSoilItem(targetItem)) {
            int floorY = taskSurfaceY != null ? taskSurfaceY - 2 : sPos.getY() - 1;
            if (pos.getY() < Math.max(sPos.getY() - 2, floorY)) return false;
            if (level.getBlockState(pos.below()).isAir()) return false;
            BlockPos abovePos = pos.above();
            BlockState above = level.getBlockState(abovePos);
            if (!(above.isAir() || above.is(Blocks.SHORT_GRASS) || above.is(Blocks.TALL_GRASS) || above.is(Blocks.SNOW))) {
                return false;
            }
            int openNeighbors = 0;
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockState adj = level.getBlockState(abovePos.relative(dir));
                if (adj.isAir() || adj.canBeReplaced()) {
                    openNeighbors++;
                }
            }
            int minOpen = (taskSurfaceY != null && pos.getY() < taskSurfaceY) ? 3 : 2;
            return openNeighbors >= minOpen;
        }
        if (taskSurfaceY == null) {
            taskSurfaceY = servant.blockPosition().getY() - 1;
        }
        // Prevent mining deep vertical pit-traps downward into flat/thin stone floors; prefer cliff faces (y >= feet)
        if (pos.getY() < sPos.getY()) {
            if (pos.getY() < Math.max(sPos.getY() - 1, taskSurfaceY)) {
                return false;
            }
            if (level.getBlockState(pos.below()).isAir() || level.getBlockState(pos.below()).canBeReplaced()) {
                return false;
            }
            BlockPos abovePos = pos.above();
            int openSides = 0;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (level.getBlockState(abovePos.relative(d)).canBeReplaced()) openSides++;
            }
            if (openSides < 2) return false;
        }
        // Stone / ores must be exposed to air (not buried blindly deep underground)
        return ServantProtectionHelper.isExposedToAir(level, pos);
    }

    private static boolean isSurfaceSoilItem(Item item) {
        return item == Items.DIRT || item == Items.SAND || item == Items.GRAVEL || item == Items.CLAY_BALL;
    }

    private boolean isSafeBlockSourceForItem(ServerLevel level, BlockPos pos, BlockState state, Item targetItem) {
        return isBlockSourceForItem(state, targetItem) && isSafeTargetPosition(level, pos, targetItem);
    }

    /**
     * Safe stepped stone quarry for flat plains worlds where no stone is exposed on the surface.
     * Steps down 2-wide stairs away from buildings until hitting natural stone, never trapping the servant.
     */
    private boolean tryQuarryStoneStep(ServerLevel level) {
        if (quarryOrigin == null) {
            BlockPos base = servant.getHomePos() != null ? servant.getHomePos() : servant.blockPosition();
            for (int dist = 8; dist <= 20; dist += 4) {
                for (int[] dir : EXPLORE_DIRS) {
                    BlockPos cand = findSurfacePos(level, base.offset(dir[0] * dist, 0, dir[1] * dist));
                    if (cand != null && !ServantProtectionHelper.isProtectedPlayerStructure(level, cand)) {
                        quarryOrigin = cand;
                        break;
                    }
                }
                if (quarryOrigin != null) break;
            }
            if (quarryOrigin == null) return false;
        }

        // Dig descending stepped staircase (+X) up to 7 steps deep until natural stone is exposed
        for (int step = 0; step <= 7; step++) {
            int qx = quarryOrigin.getX() + step;
            int qy = quarryOrigin.getY() - step;
            int qz = quarryOrigin.getZ();
            for (int dy = 2; dy >= 0; dy--) {
                for (int dz = 0; dz <= 1; dz++) {
                    BlockPos target = new BlockPos(qx, qy + dy, qz + dz);
                    BlockState s = level.getBlockState(target);
                    if (!s.isAir() && s.getDestroySpeed(level, target) >= 0
                            && !ServantProtectionHelper.isProtectedPlayerStructure(level, target)
                            && !ServantProtectionHelper.hasImportantBlockAbove(level, target)) {
                        if (moveNear(target, 3.8)) {
                            mineBlockTick(level, target);
                        }
                        return true;
                    }
                }
            }
        }
        // Clear expanding 7x5 stone cavern at bottom of quarry before restarting elsewhere
        int bottomY = quarryOrigin.getY() - 7;
        for (int dx = 6; dx <= 12; dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                for (int dz = -1; dz <= 3; dz++) {
                    BlockPos target = new BlockPos(quarryOrigin.getX() + dx, bottomY + dy, quarryOrigin.getZ() + dz);
                    BlockState s = level.getBlockState(target);
                    if (!s.isAir() && s.getDestroySpeed(level, target) >= 0
                            && !ServantProtectionHelper.isProtectedPlayerStructure(level, target)) {
                        if (moveNear(target, 3.8)) {
                            mineBlockTick(level, target);
                        }
                        return true;
                    }
                }
            }
        }
        quarryOrigin = null;
        return false;
    }

    /**
     * Escapes a pit/hole by pillaring up with dirt/cobble when sky is clear, or carving a 2-high stair exit.
     */
    private boolean tryEscapePit(ServerLevel level) {
        BlockPos pos = servant.blockPosition();
        // Count horizontal solid walls around feet/body so we NEVER pillar upward on open ground or hilltops!
        int wallSides = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockState feetSide = level.getBlockState(pos.relative(d));
            BlockState headSide = level.getBlockState(pos.above().relative(d));
            if ((!feetSide.isAir() && !feetSide.canBeReplaced())
                    || (!headSide.isAir() && !headSide.canBeReplaced())) {
                wallSides++;
            }
        }
        if (wallSides < 3) {
            return false;
        }

        // Truly enclosed in a pit/hole: Jump and pillar up if sky/headroom is open and servant carries dirt or cobblestone
        if (level.getBlockState(pos).canBeReplaced()
                && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(pos.above(2)).isAir()) {
            Item pillarItem = servant.getInventory().countItem(Items.DIRT) > 0 ? Items.DIRT
                    : (servant.getInventory().countItem(Items.COBBLESTONE) > 0 ? Items.COBBLESTONE : Items.AIR);
            if (pillarItem != Items.AIR && servant.getInventory().consumeItem(pillarItem, 1)) {
                servant.teleportTo(pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5);
                BlockState place = pillarItem == Items.DIRT ? Blocks.DIRT.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
                level.setBlock(pos, place, Block.UPDATE_ALL);
                stuckTicks = 0;
                return true;
            }
        }

        // Option 2: Carve a 2-high exit step horizontally out of pit walls
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos stepHead = pos.relative(d).above(2);
            BlockPos stepMid = pos.relative(d).above();
            for (BlockPos check : new BlockPos[]{pos.above(2), stepHead, stepMid}) {
                BlockState s = level.getBlockState(check);
                if (!s.isAir() && s.getDestroySpeed(level, check) >= 0
                        && !ServantProtectionHelper.isProtectedPlayerStructure(level, check)) {
                    mineBlockTick(level, check);
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Escapes being stranded atop a steep hill/cliff edge by finding a lower walkable path
     * or carving one safe unprotected natural dirt/grass step down.
     */
    private boolean tryDescendHighGround(ServerLevel level) {
        BlockPos pos = servant.blockPosition();
        // 1. Try walking to a reachable lower standable spot nearby (within 5x5)
        for (int r = 1; r <= 5; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    BlockPos surf = findSurfacePos(level, pos.offset(dx, 0, dz));
                    if (surf == null) continue;
                    BlockPos stand = surf.above();
                    if (stand.getY() < pos.getY() && stand.getY() >= pos.getY() - 3) {
                        Path path = servant.getNavigation().createPath(stand, 0);
                        if (path != null && path.canReach()) {
                            servant.getNavigation().moveTo(path, 1.2);
                            stuckTicks = 0;
                            return true;
                        }
                    }
                }
            }
        }
        // 2. If truly stranded atop a steep pinnacle, carve one adjacent unprotected natural soil block to create a step
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos ledge = pos.below().relative(d);
            BlockState ls = level.getBlockState(ledge);
            if ((ls.is(Blocks.DIRT) || ls.is(Blocks.GRASS_BLOCK) || ls.is(Blocks.SAND) || ls.is(Blocks.GRAVEL))
                    && !ServantProtectionHelper.isProtectedPlayerStructure(level, ledge)
                    && !ServantProtectionHelper.hasImportantBlockAbove(level, ledge)) {
                mineBlockTick(level, ledge);
                return true;
            }
        }
        return false;
    }

    private boolean mineBlockTick(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(level, pos) < 0) {
            resetMiningProgress();
            return true;
        }

        if (!pos.equals(activeMiningPos)) {
            resetMiningProgress();
            activeMiningPos = pos.immutable();
            ItemStack tool = servant.equipBestToolFor(state, false);
            float hardness = state.getDestroySpeed(level, pos);
            float speed = Math.max(1.0f, tool.getDestroySpeed(state));
            miningRequiredTicks = hardness <= 0.05f ? 2 : Math.max(6, Math.min(80, Math.round(hardness * 16.0f / speed)));
        }

        servant.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        miningTicks++;
        if (miningTicks % 6 == 1) {
            servant.swing(InteractionHand.MAIN_HAND);
            SoundType sound = state.getSoundType(level, pos, servant);
            level.playSound(null, pos, sound.getHitSound(), SoundSource.BLOCKS, 0.45f, 1.0f);
        }

        int stage = Math.min(9, (miningTicks * 10) / Math.max(1, miningRequiredTicks));
        level.destroyBlockProgress(servant.getId(), pos, stage);

        if (miningTicks >= miningRequiredTicks) {
            ItemStack tool = servant.getMainHandItem();
            List<ItemStack> drops = Block.getDrops(state, level, pos, level.getBlockEntity(pos), servant, tool);
            level.destroyBlock(pos, false);
            level.destroyBlockProgress(servant.getId(), pos, -1);

            for (ItemStack drop : drops) {
                int count = drop.getCount();
                ItemStack rem = servant.getInventory().insertStack(drop);
                int kept = count - rem.getCount();
                servant.incrementItemsCollected(kept);
                if (!rem.isEmpty()) {
                    Block.popResource(level, pos, rem);
                }
            }
            if (!tool.isEmpty() && tool.isDamageableItem()) {
                tool.hurtAndBreak(1, servant, EquipmentSlot.MAINHAND);
            }
            servant.incrementBlocksMined();
            resetMiningProgress();
            return true;
        }
        return false;
    }

    private void resetMiningProgress() {
        if (activeMiningPos != null && servant.level() instanceof ServerLevel serverLevel) {
            serverLevel.destroyBlockProgress(servant.getId(), activeMiningPos, -1);
        }
        activeMiningPos = null;
        miningTicks = 0;
    }

    private boolean trySmeltStep(ServerLevel level, ServantInventory inv, SmeltingRecipe recipe, Item outputItem) {
        if (recipe.getIngredients().isEmpty()) return false;
        net.minecraft.world.item.crafting.Ingredient inputIng = recipe.getIngredients().get(0);
        int haveInput = inv.countMatching(inputIng::test);
        if (haveInput <= 0) {
            BlockPos chest = findAnyAvailableStorage(level);
            if (chest != null) {
                ServantStorageHelper.withdrawInto(level, chest, inputIng::test, 8, inv);
                haveInput = inv.countMatching(inputIng::test);
            }
        }
        if (haveInput <= 0) return false;

        if (fuelTicksRemaining <= 0) {
            if (inv.consumeItem(Items.COAL, 1) || inv.consumeItem(Items.CHARCOAL, 1)) {
                fuelTicksRemaining = 400;
            } else if (inv.consumeMatching(s -> s.is(ItemTags.PLANKS), 1) > 0) {
                fuelTicksRemaining = 100;
            } else {
                // Keep at least 1 log intact as input if smelting logs into charcoal
                boolean smeltingLogs = inputIng.test(new ItemStack(Items.OAK_LOG))
                        || inputIng.test(new ItemStack(Items.BIRCH_LOG))
                        || inputIng.test(new ItemStack(Items.SPRUCE_LOG));
                int totalLogs = countAllLogs(inv);
                if ((!smeltingLogs || totalLogs >= 2) && inv.consumeMatching(s -> s.is(ItemTags.LOGS), 1) > 0) {
                    fuelTicksRemaining = 100;
                } else {
                    return false;
                }
            }
        }

        fuelTicksRemaining--;
        smeltTicks++;
        if (smeltTicks >= 45) {
            smeltTicks = 0;
            if (inv.consumeMatching(inputIng::test, 1) > 0) {
                inv.insertStack(new ItemStack(outputItem, 1));
                servant.incrementItemsCollected(1);
                servant.swing(InteractionHand.MAIN_HAND);
            }
        }
        return true;
    }

    private boolean tryRefillWaterBucket(ServerLevel level) {
        if (cachedScanTarget != null) {
            BlockState s = level.getBlockState(cachedScanTarget);
            if (!s.is(Blocks.WATER) || !s.getFluidState().isSource()
                    || isRecentlySkipped(cachedScanTarget, level.getGameTime())) {
                cachedScanTarget = null;
            }
        }
        if (cachedScanTarget == null && scanCooldown <= 0) {
            final int[] checks = {0};
            cachedScanTarget = findNearestBlock(level, servant.blockPosition(), CLOSE_SCAN_RADIUS, 6,
                    s -> s.is(Blocks.WATER) && s.getFluidState().isSource(),
                    pos -> {
                        if (isRecentlySkipped(pos, level.getGameTime())) return false;
                        if (checks[0] < 10) {
                            checks[0]++;
                            return isReachableForWork(pos, 3.2);
                        }
                        return false;
                    });
            scanCooldown = cachedScanTarget == null ? 40 : 12;
        }
        if (cachedScanTarget == null) return false;
        if (stuckTicks >= 80) {
            skippedBlocksUntil.put(cachedScanTarget, level.getGameTime() + 500);
            cachedScanTarget = null;
            stuckTicks = 0;
            noPathTicks = 0;
            return false;
        }
        if (moveNear(cachedScanTarget, 3.2)) {
            if (servant.getInventory().consumeItem(Items.BUCKET, 1)) {
                servant.getInventory().insertStack(new ItemStack(Items.WATER_BUCKET, 1));
                servant.swing(InteractionHand.MAIN_HAND);
                cachedScanTarget = null;
                return true;
            }
        }
        return true;
    }

    private boolean tryHuntMobForDrop(ServerLevel level, String mobId) {
        BlockPos anchor = servant.getWorkPos() != null ? servant.getWorkPos() : servant.blockPosition();
        LivingEntity target = findThreatNear(level, anchor, 48, false, true, mobId);
        if (target != null) {
            boolean aliveBefore = target.isAlive();
            attackTarget(level, target);
            if (aliveBefore && !target.isAlive()) {
                servant.incrementMobsDefeated();
            }
            return true;
        }
        return false;
    }

    private boolean attackTarget(ServerLevel level, LivingEntity target) {
        servant.equipBestToolFor(null, true);
        servant.getLookControl().setLookAt(target, 30.0F, 30.0F);
        double distSq = servant.distanceToSqr(target);
        if (distSq > 5.5) {
            servant.getNavigation().moveTo(target, 1.25);
            return false;
        }
        servant.getNavigation().stop();
        if (attackCooldown <= 0) {
            servant.swing(InteractionHand.MAIN_HAND);
            servant.doHurtTarget(target);
            attackCooldown = 14;
        }
        return true;
    }

    private boolean seekNearbyItemDrop(ServerLevel level, @Nullable Item filterItem, int radius) {
        return seekMatchingItemDrop(level, filterItem == null ? s -> true : s -> s.is(filterItem), radius);
    }

    private boolean seekMatchingItemDrop(ServerLevel level, Predicate<ItemStack> filter, int radius) {
        ServantInventory inv = servant.getInventory();
        AABB box = servant.getBoundingBox().inflate(radius, 8, radius);
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, box, e ->
                e.isAlive() && !e.hasPickUpDelay() && filter.test(e.getItem()) && inv.hasSpaceFor(e.getItem()));
        if (items.isEmpty()) return false;
        ItemEntity closest = items.get(0);
        double best = closest.distanceToSqr(servant);
        for (int i = 1; i < items.size(); i++) {
            double d = items.get(i).distanceToSqr(servant);
            if (d < best) {
                best = d;
                closest = items.get(i);
            }
        }
        movingThisTick = true;
        servant.getNavigation().moveTo(closest, 1.2);
        return true;
    }

    private @Nullable LivingEntity findThreatNear(
            ServerLevel level,
            BlockPos anchor,
            int radius,
            boolean includeHostiles,
            boolean includeSpecificOrNeutral,
            String specificEntityId
    ) {
        AABB box = new AABB(anchor).inflate(radius, Math.max(8, radius / 2.0), radius);
        List<LivingEntity> candidates = level.getEntitiesOfClass(LivingEntity.class, box, e -> {
            if (!e.isAlive() || e == servant || servant.isOwnedBy(e)) return false;
            if (e instanceof Player) return false;
            if (e instanceof ServantEntity other) {
                UUID myOwner = servant.getOwnerUuid();
                if (myOwner != null && myOwner.equals(other.getOwnerUuid())) return false;
            }
            if (!specificEntityId.isEmpty()) {
                ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
                return id != null && id.toString().equals(specificEntityId);
            }
            boolean hostile = (e instanceof Monster || e instanceof Enemy);
            if (hostile) return includeHostiles;
            return includeSpecificOrNeutral && e instanceof Mob;
        });

        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : candidates) {
            double d = e.distanceToSqr(servant);
            if (d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }

    private void deliverAllToOwner(ServerLevel level, @Nullable Item specificItem) {
        deliverAllToOwner(level, specificItem, false, false);
    }

    private void deliverAllToOwner(ServerLevel level, @Nullable Item specificItem, boolean allRawFish, boolean allLogs) {
        Player owner = getOwner(level);
        if (owner == null) return;
        if (servant.distanceToSqr(owner) > 16.0) {
            teleportNear(level, owner.blockPosition());
        }
        ServantInventory inv = servant.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            if (allRawFish) {
                if (!isRawFishItem(stack.getItem())) continue;
            } else if (allLogs) {
                if (!stack.is(ItemTags.LOGS)) continue;
            } else if (specificItem != null) {
                if (!stack.is(specificItem)) continue;
            } else if (isEssentialToolOrFood(stack)) {
                continue;
            }
            ItemStack toGive = stack.copy();
            if (!owner.getInventory().add(toGive)) {
                servant.spawnAtLocation(toGive);
            }
            inv.setItem(i, ItemStack.EMPTY);
        }
        if (specificItem != null && servant.getMainHandItem().is(specificItem)) {
            ItemStack heldGift = servant.getMainHandItem().copy();
            servant.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            if (!owner.getInventory().add(heldGift)) {
                servant.spawnAtLocation(heldGift);
            }
        }
        inv.setChanged();
        servant.notifyOwner("Delivered items to you!");
    }

    private boolean moveNear(BlockPos target, double maxReach) {
        BlockPos sPos = servant.blockPosition();
        double horizSq = (sPos.getX() - target.getX()) * (sPos.getX() - target.getX())
                + (sPos.getZ() - target.getZ()) * (sPos.getZ() - target.getZ());
        int dy = target.getY() - sPos.getY();
        boolean isTreeLog = servant.level() instanceof ServerLevel sl && sl.getBlockState(target).is(BlockTags.LOGS);
        boolean withinHeight = isTreeLog ? (dy >= -3 && dy <= 6) : (Math.abs(dy) <= 3);
        double reachLimitSq = isTreeLog ? (maxReach * maxReach) : (maxReach * maxReach);
        double distSq = isTreeLog ? horizSq : sPos.distSqr(target);
        if (distSq <= reachLimitSq && withinHeight) {
            servant.getNavigation().stop();
            noPathTicks = 0;
            return true;
        }
        movingThisTick = true;
        boolean needRepath = servant.getNavigation().isDone()
                || (servant.tickCount % 30 == 0 && distSq > 25.0);
        if (needRepath) {
            boolean started = false;
            if (servant.level() instanceof ServerLevel sLevel) {
                BlockPos navGoal = isTreeLog ? getTreeBaseGround(sLevel, target) : target;
                Path path = createSteppedPath(sLevel, navGoal);
                if (path != null && path.canReach()) {
                    started = servant.getNavigation().moveTo(path, 1.2);
                } else {
                    BlockPos approach = findWalkableApproachBlock(sLevel, navGoal);
                    if (approach != null) {
                        Path appPath = servant.getNavigation().createPath(approach, 0);
                        if (appPath != null && appPath.canReach()) {
                            started = servant.getNavigation().moveTo(appPath, 1.2);
                        }
                    }
                    if (!started && path != null) {
                        started = servant.getNavigation().moveTo(path, 1.2);
                    }
                }
            } else {
                started = servant.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1.2);
            }
            if (started) {
                noPathTicks = 0;
            } else if (servant.getNavigation().isDone()) {
                noPathTicks += 12;
            }
        } else if (servant.getNavigation().isDone()) {
            noPathTicks++;
        }
        return false;
    }

    private boolean moveNearHorizontal(BlockPos target, int baseY, double maxHorizReach) {
        double dx = servant.getX() - (target.getX() + 0.5);
        double dz = servant.getZ() - (target.getZ() + 0.5);
        if (dx * dx + dz * dz <= maxHorizReach * maxHorizReach) {
            servant.getNavigation().stop();
            noPathTicks = 0;
            return true;
        }
        movingThisTick = true;
        if (servant.tickCount % 15 == 0 && (servant.getNavigation().isDone() || servant.tickCount % 30 == 0)) {
            if (servant.level() instanceof ServerLevel sLevel) {
                BlockPos standGoal = findBuildStandPos(sLevel, target, baseY, maxHorizReach);
                if (standGoal != null) {
                    servant.getNavigation().moveTo(standGoal.getX() + 0.5, standGoal.getY(), standGoal.getZ() + 0.5, 1.25);
                } else {
                    BlockPos surf = findSurfacePos(sLevel, target);
                    BlockPos dest = surf != null ? surf.above() : new BlockPos(target.getX(), baseY, target.getZ());
                    servant.getNavigation().moveTo(dest.getX() + 0.5, dest.getY(), dest.getZ() + 0.5, 1.2);
                }
            } else {
                servant.getNavigation().moveTo(target.getX() + 0.5, baseY, target.getZ() + 0.5, 1.2);
            }
        }
        return false;
    }

    private @Nullable BlockPos findBuildStandPos(ServerLevel level, BlockPos target, int baseY, double maxHorizReach) {
        double safeReach = Math.max(2.0, maxHorizReach - 1.5);
        double innerMaxSq = safeReach * safeReach;
        int maxR = Math.min(6, (int) Math.floor(safeReach));
        List<BlockPos> candidates = new ArrayList<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int[] dyOrder = {0, -1, 1, 2};
        for (int dy : dyOrder) {
            int y = baseY + dy;
            for (int r = 1; r <= maxR; r++) {
                for (int px = -r; px <= r; px++) {
                    for (int pz = -r; pz <= r; pz++) {
                        if (Math.abs(px) != r && Math.abs(pz) != r) continue;
                        if (px * px + pz * pz > innerMaxSq) continue;
                        m.set(target.getX() + px, y, target.getZ() + pz);
                        if (!level.isLoaded(m)) continue;
                        if (!level.getBlockState(m).canBeReplaced()
                                || !level.getBlockState(m.above()).isAir()
                                || level.getBlockState(m.below()).isAir()
                                || !level.getBlockState(m.below()).getFluidState().isEmpty()) {
                            continue;
                        }
                        candidates.add(m.immutable());
                    }
                }
            }
        }
        if (candidates.isEmpty()) return null;
        BlockPos sPos = servant.blockPosition();
        candidates.sort((a, b) -> Double.compare(a.distSqr(sPos), b.distSqr(sPos)));
        // Rotate candidate index smoothly if stalled instead of flood-filling A* repeatedly
        int idx = (stuckTicks >= 40) ? Math.min(candidates.size() - 1, (servant.tickCount / 15) % Math.min(6, candidates.size())) : 0;
        return candidates.get(idx);
    }

    private void exploreNextSector(ServerLevel level, BlockPos anchor) {
        movingThisTick = true;
        if (wanderCooldown > 0 || !servant.getNavigation().isDone()) return;
        int[] dir = EXPLORE_DIRS[exploreDirIndex % EXPLORE_DIRS.length];
        BlockPos rawGoal = anchor.offset(dir[0] * exploreStepDist, 0, dir[1] * exploreStepDist);
        // If far beyond follow-step reach, advance 36 blocks along vector toward goal using surface height
        BlockPos sPos = servant.blockPosition();
        double dist = Math.sqrt(sPos.distSqr(rawGoal));
        BlockPos stepTarget = rawGoal;
        if (dist > 40.0) {
            double scale = 36.0 / dist;
            stepTarget = new BlockPos(
                    (int) Math.round(sPos.getX() + (rawGoal.getX() - sPos.getX()) * scale),
                    sPos.getY(),
                    (int) Math.round(sPos.getZ() + (rawGoal.getZ() - sPos.getZ()) * scale)
            );
        }
        BlockPos surface = findSurfacePos(level, stepTarget);
        BlockPos dest = surface != null ? surface.above() : stepTarget;
        if (level.isLoaded(dest)) {
            servant.getNavigation().moveTo(dest.getX() + 0.5, dest.getY(), dest.getZ() + 0.5, 1.15);
        }
        // Only rotate to next sector once close to sector edge or destination is unloaded
        if (dist <= 42.0 || !level.isLoaded(dest)) {
            exploreDirIndex = (exploreDirIndex + 1) % EXPLORE_DIRS.length;
            if (exploreDirIndex == 0) {
                exploreStepDist = exploreStepDist >= 144 ? 48 : exploreStepDist + 32;
            }
        }
        wanderCooldown = 40;
    }

    private @Nullable BlockPos findSurfacePos(ServerLevel level, BlockPos near) {
        if (!level.isLoaded(near)) return null;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = Math.min(level.getMaxBuildHeight() - 2, near.getY() + 12); y >= Math.max(level.getMinBuildHeight() + 2, near.getY() - 12); y--) {
            p.set(near.getX(), y, near.getZ());
            if (level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir() && !level.getBlockState(p.below()).isAir()) {
                return p.below();
            }
        }
        return null;
    }

    private void teleportNear(ServerLevel level, BlockPos target) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                BlockPos cand = target.offset(dx, 0, dz);
                if (level.getBlockState(cand).isAir() && level.getBlockState(cand.above()).isAir()
                        && !level.getBlockState(cand.below()).isAir()) {
                    servant.teleportTo(cand.getX() + 0.5, cand.getY(), cand.getZ() + 0.5);
                    servant.getNavigation().stop();
                    return;
                }
            }
        }
        servant.teleportTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
    }

    private @Nullable Player getOwner(ServerLevel level) {
        UUID ownerId = servant.getOwnerUUID();
        return ownerId == null ? null : level.getServer().getPlayerList().getPlayer(ownerId);
    }

    private @Nullable BlockPos findAnyAvailableStorage(ServerLevel level) {
        BlockPos linked = servant.getStoragePos();
        if (linked != null && ServantStorageHelper.isStorageBlock(level, linked)) {
            return linked;
        }
        return ServantStorageHelper.findNearestStorage(level, servant.blockPosition(), 24);
    }

    private @Nullable BlockPos findStorageWithItem(ServerLevel level, Item item) {
        return findStorageWithMatching(level, stack -> stack.is(item));
    }

    private @Nullable BlockPos findStorageWithMatching(ServerLevel level, Predicate<ItemStack> predicate) {
        BlockPos linked = servant.getStoragePos();
        if (linked != null
                && !isRecentlySkipped(linked, level.getGameTime())
                && ServantStorageHelper.isStorageBlock(level, linked)
                && ServantStorageHelper.countMatchingInStorage(level, linked, predicate) > 0) {
            return linked;
        }
        return ServantStorageHelper.findStorageMatching(level, servant.blockPosition(), 20, predicate,
                pos -> !isRecentlySkipped(pos, level.getGameTime()), true);
    }

    private boolean hasMaterialOrCanQuickFetch(ServerLevel level, ServantInventory inv, Item needed, boolean autoGather) {
        if (needed == Items.AIR) return true;
        if (inv.countItem(needed) > 0) return true;
        if (needed == Items.WATER_BUCKET && inv.countItem(Items.BUCKET) > 0) return true;
        if (findStorageWithItem(level, needed) != null) return true;
        if (autoGather && isDirectlyGatherableOnSurface(level, needed)) return true;
        return !ServantRecipeHelper.findCraftingPlans(level, needed).isEmpty() && autoGather && isCraftableFromSurface(needed);
    }

    private static boolean isCraftableFromSurface(Item item) {
        return item == Items.OAK_PLANKS || item == Items.STICK || item == Items.CHEST
                || item == Items.CRAFTING_TABLE || item == Items.FURNACE
                || item == Items.OAK_SLAB || item == Items.COBBLESTONE_SLAB
                || item == Items.OAK_FENCE || item == Items.OAK_FENCE_GATE
                || item == Items.OAK_DOOR || item == Items.OAK_TRAPDOOR
                || item == Items.LADDER || item == Items.TORCH || item == Items.COMPOSTER
                || item == Items.STONE_BRICKS;
    }

    private boolean isDirectlyGatherableOnSurface(ServerLevel level, Item item) {
        return item == Items.COBBLESTONE || item == Items.STONE || item == Items.STONE_BRICKS
                || item == Items.DIRT || item == Items.SAND || item == Items.GRAVEL
                || item == Items.OAK_LOG || item == Items.WHEAT_SEEDS
                || item == Items.OAK_SAPLING || item == Items.SUGAR_CANE
                || isCraftableFromSurface(item);
    }

    private static String formatMissingSet(Set<Item> items) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (Item item : items) {
            if (i > 0) sb.append(", ");
            sb.append(item.getDescription().getString());
            if (++i >= 4) break;
        }
        return sb.toString();
    }

    private void clearOneJunkSlot(ServerLevel level, ServantInventory inv, Item keepTarget, boolean keepAnyLogs) {
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                if (s.isEmpty() || s.is(keepTarget) || isEssentialToolOrFood(s)) continue;
                if (keepAnyLogs && s.is(ItemTags.LOGS)) continue;
                boolean commonJunk = s.is(Items.WHEAT_SEEDS) || s.is(Items.APPLE)
                        || s.is(ItemTags.SAPLINGS) || s.is(ItemTags.FLOWERS)
                        || s.is(Items.STICK) || s.is(Items.FLINT) || s.is(Items.ROTTEN_FLESH);
                boolean bulkFiller = (pass == 1) && (s.is(Items.DIRT) || s.is(Items.GRAVEL))
                        && keepTarget != Items.DIRT && keepTarget != Items.GRAVEL;
                if (commonJunk || bulkFiller) {
                    servant.spawnAtLocation(s.copy());
                    inv.setItem(i, ItemStack.EMPTY);
                    inv.setChanged();
                    return;
                }
            }
        }
    }

    private boolean isInventoryNearlyFull() {
        int empty = 0;
        for (int i = 0; i < servant.getInventory().getContainerSize(); i++) {
            if (servant.getInventory().getItem(i).isEmpty()) empty++;
        }
        return empty <= 3;
    }

    private boolean isRecentlySkipped(BlockPos pos, long gameTime) {
        Long until = skippedBlocksUntil.get(pos);
        if (until == null) return false;
        if (gameTime >= until) {
            skippedBlocksUntil.remove(pos);
            return false;
        }
        return true;
    }

    private static boolean isStepComplete(ServerLevel level, BlockPos pos, BlockState desired) {
        BlockState existing = level.getBlockState(pos);
        if (desired.isAir()) return existing.isAir() || existing.canBeReplaced();
        if (existing.getBlock() != desired.getBlock()) return false;
        if (desired.getBlock() == Blocks.WATER || desired.getBlock() == Blocks.LAVA) {
            return existing.getFluidState().isSource();
        }
        return true;
    }

    private int countRemainingNeededForBlueprint(ServerLevel level, BlockPos origin, FarmBlueprint bp, Item targetItem) {
        int count = 0;
        for (FarmBlueprint.Step s : bp.steps()) {
            if (FarmBlueprint.itemForBlockState(s.state()) == targetItem) {
                if (!isStepComplete(level, origin.offset(s.offset()), s.state())) {
                    count++;
                }
            }
        }
        return count;
    }

    private @Nullable BlockPos findNearestBlock(
            ServerLevel level,
            BlockPos center,
            int maxHorizRadius,
            int maxVertRadius,
            Predicate<BlockState> statePred
    ) {
        return findNearestBlockRange(level, center, 0, maxHorizRadius, maxVertRadius, statePred, pos -> true);
    }

    private @Nullable BlockPos findNearestPos(
            ServerLevel level,
            BlockPos center,
            int maxHorizRadius,
            int maxVertRadius,
            Predicate<BlockPos> posPred
    ) {
        return findNearestBlockRange(level, center, 0, maxHorizRadius, maxVertRadius, null, posPred);
    }

    private @Nullable BlockPos findNearestBlock(
            ServerLevel level,
            BlockPos center,
            int maxHorizRadius,
            int maxVertRadius,
            @Nullable Predicate<BlockState> statePred,
            Predicate<BlockPos> posPred
    ) {
        return findNearestBlockRange(level, center, 0, maxHorizRadius, maxVertRadius, statePred, posPred);
    }

    private @Nullable BlockPos findNearestBlockRange(
            ServerLevel level,
            BlockPos center,
            int minHorizRadius,
            int maxHorizRadius,
            int maxVertRadius,
            @Nullable Predicate<BlockState> statePred,
            Predicate<BlockPos> posPred
    ) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int r = minHorizRadius; r <= maxHorizRadius; r++) {
            int dyDown = Math.min(8, Math.min(maxVertRadius, r + 2));
            int dyUp = Math.min(maxVertRadius, r + 4);
            // Prefer surface / same-level / upward blocks before downward blocks
            for (int dy = 0; dy <= dyUp; dy++) {
                int y = center.getY() + dy;
                if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) continue;
                BlockPos hit = scanRing(level, center, cursor, r, y, statePred, posPred);
                if (hit != null) return hit;
            }
            for (int dy = -1; dy >= -dyDown; dy--) {
                int y = center.getY() + dy;
                if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) continue;
                BlockPos hit = scanRing(level, center, cursor, r, y, statePred, posPred);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private @Nullable BlockPos scanRing(
            ServerLevel level,
            BlockPos center,
            BlockPos.MutableBlockPos cursor,
            int r,
            int y,
            @Nullable Predicate<BlockState> statePred,
            Predicate<BlockPos> posPred
    ) {
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                cursor.set(center.getX() + dx, y, center.getZ() + dz);
                if (!level.isLoaded(cursor)) continue;
                BlockState state = level.getBlockState(cursor);
                if ((statePred == null || statePred.test(state)) && posPred.test(cursor)) {
                    return cursor.immutable();
                }
            }
        }
        return null;
    }

    private static Item resolveTaskItem(String itemId) {
        if (itemId == null || itemId.isBlank()) return Items.AIR;
        if ("fish".equalsIgnoreCase(itemId) || "any_fish".equalsIgnoreCase(itemId)) {
            return Items.COD;
        }
        if ("logs".equalsIgnoreCase(itemId) || "log".equalsIgnoreCase(itemId) || "wood".equalsIgnoreCase(itemId)) {
            return Items.OAK_LOG;
        }
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id == null) id = ResourceLocation.tryParse("minecraft:" + itemId);
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return Items.AIR;
        return BuiltInRegistries.ITEM.get(id);
    }

    private static boolean isProtectedUtilityItem(Item item) {
        return item == Items.CHEST || item == Items.TRAPPED_CHEST || item == Items.BARREL
                || item == Items.HOPPER || item == Items.FURNACE || item == Items.BLAST_FURNACE
                || item == Items.SMOKER || item == Items.CRAFTING_TABLE || item == Items.ANVIL
                || item == Items.TORCH || item == Items.LANTERN || item == Items.LADDER
                || item == Items.OAK_DOOR || item == Items.OAK_TRAPDOOR || item == Items.OAK_FENCE
                || item == Items.OAK_FENCE_GATE || item == Items.OAK_SLAB || item == Items.COBBLESTONE_SLAB
                || item == Items.OAK_PLANKS || item == Items.STICK
                || item == Items.FISHING_ROD || item == Items.SHEARS
                || item == Items.BOW || item == Items.CROSSBOW;
    }

    private static boolean isBlockSourceForItem(BlockState state, Item item) {
        if (state.isAir()) return false;
        Block block = state.getBlock();
        // Never treat player-placed cobblestone walls as natural stone source when gathering cobblestone
        if (item == Items.COBBLESTONE) {
            return block == Blocks.STONE;
        }
        if (item == Items.DIRT) {
            return block == Blocks.DIRT || block == Blocks.GRASS_BLOCK || block == Blocks.PODZOL;
        }
        if (block.asItem() == item) return true;
        if (item == Items.COBBLED_DEEPSLATE && (block == Blocks.DEEPSLATE || block == Blocks.COBBLED_DEEPSLATE)) return true;
        if (item == Items.RAW_IRON && (block == Blocks.IRON_ORE || block == Blocks.DEEPSLATE_IRON_ORE)) return true;
        if (item == Items.RAW_GOLD && (block == Blocks.GOLD_ORE || block == Blocks.DEEPSLATE_GOLD_ORE)) return true;
        if (item == Items.RAW_COPPER && (block == Blocks.COPPER_ORE || block == Blocks.DEEPSLATE_COPPER_ORE)) return true;
        if (item == Items.COAL && (block == Blocks.COAL_ORE || block == Blocks.DEEPSLATE_COAL_ORE)) return true;
        if (item == Items.DIAMOND && (block == Blocks.DIAMOND_ORE || block == Blocks.DEEPSLATE_DIAMOND_ORE)) return true;
        if (item == Items.EMERALD && (block == Blocks.EMERALD_ORE || block == Blocks.DEEPSLATE_EMERALD_ORE)) return true;
        if (item == Items.REDSTONE && (block == Blocks.REDSTONE_ORE || block == Blocks.DEEPSLATE_REDSTONE_ORE)) return true;
        if (item == Items.LAPIS_LAZULI && (block == Blocks.LAPIS_ORE || block == Blocks.DEEPSLATE_LAPIS_ORE)) return true;
        if (item == Items.QUARTZ && block == Blocks.NETHER_QUARTZ_ORE) return true;
        if (item == Items.FLINT && block == Blocks.GRAVEL) return true;
        if (item == Items.OAK_LOG) return block == Blocks.OAK_LOG || block == Blocks.STRIPPED_OAK_LOG;
        if (item == Items.BIRCH_LOG) return block == Blocks.BIRCH_LOG || block == Blocks.STRIPPED_BIRCH_LOG;
        if (item == Items.SPRUCE_LOG) return block == Blocks.SPRUCE_LOG || block == Blocks.STRIPPED_SPRUCE_LOG;
        if (item == Items.DARK_OAK_LOG) return block == Blocks.DARK_OAK_LOG || block == Blocks.STRIPPED_DARK_OAK_LOG;
        if (item == Items.ACACIA_LOG) return block == Blocks.ACACIA_LOG || block == Blocks.STRIPPED_ACACIA_LOG;
        if (item == Items.JUNGLE_LOG) return block == Blocks.JUNGLE_LOG || block == Blocks.STRIPPED_JUNGLE_LOG;
        if (item == Items.MANGROVE_LOG) return block == Blocks.MANGROVE_LOG || block == Blocks.STRIPPED_MANGROVE_LOG;
        if (item == Items.CHERRY_LOG) return block == Blocks.CHERRY_LOG || block == Blocks.STRIPPED_CHERRY_LOG;
        if (item == Items.OAK_SAPLING && state.is(BlockTags.LEAVES)) return true;
        if (item == Items.APPLE && (block == Blocks.OAK_LEAVES || block == Blocks.DARK_OAK_LEAVES)) return true;
        if (item == Items.WHEAT && block instanceof CropBlock crop && block == Blocks.WHEAT && crop.isMaxAge(state)) return true;
        if (item == Items.CARROT && block instanceof CropBlock crop && block == Blocks.CARROTS && crop.isMaxAge(state)) return true;
        if (item == Items.POTATO && block instanceof CropBlock crop && block == Blocks.POTATOES && crop.isMaxAge(state)) return true;
        if (item == Items.WHEAT_SEEDS && (block == Blocks.SHORT_GRASS || block == Blocks.TALL_GRASS
                || (block instanceof CropBlock crop && block == Blocks.WHEAT && crop.isMaxAge(state)))) return true;
        if (item == Items.SUGAR_CANE && block == Blocks.SUGAR_CANE) return true;
        return false;
    }

    private static boolean isRawFishItem(Item item) {
        return item == Items.COD || item == Items.SALMON || item == Items.TROPICAL_FISH || item == Items.PUFFERFISH;
    }

    private static int countRawFish(ServantInventory inv) {
        return inv.countMatching(s -> isRawFishItem(s.getItem()));
    }

    private static int countAllLogs(ServantInventory inv) {
        return inv.countMatching(s -> s.is(ItemTags.LOGS));
    }

    private int countOwnedForGoal(ServantInventory inv, Item targetItem) {
        int total = inv.countItem(targetItem);
        if (servant.getMainHandItem().is(targetItem)) {
            total += servant.getMainHandItem().getCount();
        }
        return total;
    }

    private BlockPos getExploreAnchor() {
        if (servant.getHomePos() != null) return servant.getHomePos();
        if (servant.getWorkPos() != null) return servant.getWorkPos();
        return servant.blockPosition();
    }

    private static @Nullable BlockState sampleRequiredToolBlock(Item targetItem) {
        if (targetItem == Items.COBBLESTONE) return Blocks.STONE.defaultBlockState();
        if (targetItem == Items.COBBLED_DEEPSLATE) return Blocks.DEEPSLATE.defaultBlockState();
        if (targetItem == Items.COAL) return Blocks.COAL_ORE.defaultBlockState();
        if (targetItem == Items.RAW_IRON || targetItem == Items.IRON_INGOT) return Blocks.IRON_ORE.defaultBlockState();
        if (targetItem == Items.RAW_COPPER || targetItem == Items.COPPER_INGOT) return Blocks.COPPER_ORE.defaultBlockState();
        if (targetItem == Items.LAPIS_LAZULI) return Blocks.LAPIS_ORE.defaultBlockState();
        if (targetItem == Items.RAW_GOLD || targetItem == Items.GOLD_INGOT) return Blocks.GOLD_ORE.defaultBlockState();
        if (targetItem == Items.REDSTONE) return Blocks.REDSTONE_ORE.defaultBlockState();
        if (targetItem == Items.DIAMOND) return Blocks.DIAMOND_ORE.defaultBlockState();
        if (targetItem == Items.EMERALD) return Blocks.EMERALD_ORE.defaultBlockState();
        if (targetItem == Items.OBSIDIAN) return Blocks.OBSIDIAN.defaultBlockState();
        return null;
    }

    private boolean rawToolOk(@Nullable BlockState sample) {
        return sample == null || !sample.requiresCorrectToolForDrops()
                || servant.hasToolMatching(s -> s.isCorrectToolForDrops(sample));
    }

    private void maybeGrabUsefulToolFromChest(ServerLevel level, Item targetItem) {
        if (targetItem == Items.DIRT || targetItem == Items.SAND || targetItem == Items.GRAVEL || targetItem == Items.CLAY_BALL) {
            if (!servant.hasToolMatching(s -> s.is(ItemTags.SHOVELS))) {
                BlockPos chest = findStorageWithMatching(level, s -> s.is(ItemTags.SHOVELS));
                if (chest != null && moveNear(chest, 3.2)) {
                    ServantStorageHelper.withdrawInto(level, chest, s -> s.is(ItemTags.SHOVELS), 1, servant.getInventory());
                }
            }
        } else if (targetItem == Items.OAK_LOG) {
            if (!servant.hasToolMatching(s -> s.is(ItemTags.AXES))) {
                BlockPos chest = findStorageWithMatching(level, s -> s.is(ItemTags.AXES));
                if (chest != null && moveNear(chest, 3.2)) {
                    ServantStorageHelper.withdrawInto(level, chest, s -> s.is(ItemTags.AXES), 1, servant.getInventory());
                }
            }
        }
    }

    private ToolReadyState ensureToolForSample(
            ServerLevel level,
            BlockState sample,
            Item targetItem,
            int targetCount,
            int haveCount
    ) {
        ServantInventory inv = servant.getInventory();
        // 1. Already own a qualifying tool -> optionally upgrade Wooden -> Stone on large stone tasks
        if (servant.hasToolMatching(s -> s.isCorrectToolForDrops(sample))) {
            boolean hasStonePlus = servant.hasToolMatching(s -> s.isCorrectToolForDrops(Blocks.IRON_ORE.defaultBlockState()));
            if (!hasStonePlus && sample.is(Blocks.STONE)
                    && (targetCount == 0 || targetCount >= 16)
                    && inv.countItem(Items.COBBLESTONE) >= 6) {
                int upgraded = ServantRecipeHelper.tryCraftItem(level, inv, servant.getStoragePos(),
                        Items.STONE_PICKAXE, 1, ServantRecipeHelper.newVisitedSet());
                if (upgraded > 0) {
                    servant.notifyOwner("Upgraded to Stone Pickaxe!");
                }
            }
            servant.equipBestToolFor(sample, false);
            return ToolReadyState.READY;
        }

        // 2. Check chests within 24 blocks for any qualifying tool
        BlockPos toolChest = findStorageWithMatching(level, s -> s.isCorrectToolForDrops(sample));
        if (toolChest != null) {
            if (moveNear(toolChest, 3.2)) {
                int pulled = ServantStorageHelper.withdrawInto(level, toolChest,
                        s -> s.isCorrectToolForDrops(sample), 1, inv);
                if (pulled > 0) {
                    servant.equipBestToolFor(sample, false);
                }
            }
            return ToolReadyState.ACQUIRING;
        }

        // 3. Try crafting the best qualifying pickaxe from existing inventory/storage mats
        Item[] pickCandidates = {Items.IRON_PICKAXE, Items.STONE_PICKAXE, Items.WOODEN_PICKAXE};
        for (Item pick : pickCandidates) {
            if (!new ItemStack(pick).isCorrectToolForDrops(sample)) continue;
            int crafted = ServantRecipeHelper.tryCraftItem(level, inv, findAnyAvailableStorage(level),
                    pick, 1, ServantRecipeHelper.newVisitedSet());
            if (crafted > 0) {
                servant.equipBestToolFor(sample, false);
                servant.notifyOwner("Crafted " + pick.getDescription().getString() + " to mine!");
                return ToolReadyState.ACQUIRING;
            }
        }

        // 4. If Wooden Pickaxe works for this block, chop natural logs (any species) to craft Planks -> Sticks -> Wooden Pickaxe
        if (new ItemStack(Items.WOODEN_PICKAXE).isCorrectToolForDrops(sample)) {
            if (countAllLogs(inv) < 2 && tryMineResourceForLogs(level)) {
                return ToolReadyState.ACQUIRING;
            }
            return ToolReadyState.UNOBTAINABLE;
        }

        // 5. If Stone Pickaxe works (e.g. Iron Ore), ensure Wooden Pickaxe first, mine 3 Cobble + sticks, then craft Stone Pickaxe
        if (new ItemStack(Items.STONE_PICKAXE).isCorrectToolForDrops(sample)) {
            if (!servant.hasToolMatching(s -> s.is(ItemTags.PICKAXES))) {
                ToolReadyState woodStep = ensureToolForSample(level, Blocks.STONE.defaultBlockState(), Items.COBBLESTONE, 3, inv.countItem(Items.COBBLESTONE));
                if (woodStep == ToolReadyState.ACQUIRING) return ToolReadyState.ACQUIRING;
            }
            if (servant.hasToolMatching(s -> s.is(ItemTags.PICKAXES))) {
                if (countAllLogs(inv) < 1 && inv.countItem(Items.STICK) < 2 && inv.countMatching(s -> s.is(ItemTags.PLANKS)) < 2) {
                    if (tryMineResourceForLogs(level)) return ToolReadyState.ACQUIRING;
                }
                if (inv.countItem(Items.COBBLESTONE) < 3) {
                    if (tryMineResourceForItem(level, Items.COBBLESTONE) || tryQuarryStoneStep(level)) {
                        return ToolReadyState.ACQUIRING;
                    }
                }
            }
        }

        return ToolReadyState.UNOBTAINABLE;
    }

    private boolean tryFishStep(ServerLevel level, String itemName, String prog) {
        ServantInventory inv = servant.getInventory();
        // 1. Obtain or withdraw a Fishing Rod if not already held/carried
        if (!servant.hasToolMatching(s -> s.is(Items.FISHING_ROD))) {
            BlockPos rodChest = findStorageWithMatching(level, s -> s.is(Items.FISHING_ROD));
            if (rodChest != null) {
                if (moveNear(rodChest, 3.2)) {
                    ServantStorageHelper.withdrawInto(level, rodChest, s -> s.is(Items.FISHING_ROD), 1, inv);
                } else {
                    servant.setStatusMessage("Walking to chest for Fishing Rod");
                }
                return true;
            }
            int craftedRod = ServantRecipeHelper.tryCraftItem(level, inv, servant.getStoragePos(),
                    Items.FISHING_ROD, 1, ServantRecipeHelper.newVisitedSet());
            if (craftedRod > 0) {
                servant.notifyOwner("Crafted a Fishing Rod to catch fish!");
                return true;
            }
            // Fallback: hunt swimming live fish entities in water if no rod is available
            for (String fishMob : new String[]{"minecraft:cod", "minecraft:salmon", "minecraft:tropical_fish", "minecraft:pufferfish"}) {
                if (tryHuntMobForDrop(level, fishMob)) {
                    servant.setStatusMessage("Catching " + itemName + prog);
                    return true;
                }
            }
            if (toolPromptCooldown <= 0) {
                servant.notifyOwner("Put a Fishing Rod (or 3 Sticks + 2 String) in my backpack or nearby chest so I can fish!");
                toolPromptCooldown = 320;
            }
            servant.setStatusMessage("Need Fishing Rod for " + itemName);
            return true;
        }

        // 2. Equip Fishing Rod visibly in main hand
        ItemStack rod = servant.equipSpecificTool(s -> s.is(Items.FISHING_ROD));
        if (rod.isEmpty()) return false;

        // 3. Locate a dry reachable shoreline stand spot beside open water
        if (fishingStandPos != null && (!isValidShoreSpot(level, fishingStandPos, fishingWaterPos) || stuckTicks >= 40)) {
            if (stuckTicks >= 40) {
                skippedBlocksUntil.put(fishingStandPos, level.getGameTime() + 500);
                stuckTicks = 0;
                noPathTicks = 0;
            }
            fishingStandPos = null;
            fishingWaterPos = null;
            fishingTicks = 0;
        }
        if (fishingStandPos == null && scanCooldown <= 0) {
            BlockPos[] spot = findFishingShoreSpot(level, servant.blockPosition());
            if (spot != null) {
                fishingStandPos = spot[0];
                fishingWaterPos = spot[1];
                scanCooldown = 10;
            } else {
                scanCooldown = 30;
                return false; // Let exploreNextSector walk toward water
            }
        }
        if (fishingStandPos == null || fishingWaterPos == null) return false;

        if (!moveNear(fishingStandPos, 1.8)) {
            fishingTicks = 0;
            servant.setStatusMessage("Walking to water to fish" + prog);
            return true;
        }

        // 4. Stand on bank, face water, cast and catch from vanilla BuiltInLootTables.FISHING
        servant.getNavigation().stop();
        servant.getLookControl().setLookAt(fishingWaterPos.getX() + 0.5, fishingWaterPos.getY() + 0.9, fishingWaterPos.getZ() + 0.5);
        fishingTicks++;
        if (fishingTicks == 1) {
            servant.swing(InteractionHand.MAIN_HAND);
            level.playSound(null, servant.blockPosition(), SoundEvents.FISHING_BOBBER_THROW, SoundSource.NEUTRAL, 0.7f, 0.85f);
        } else if (fishingTicks % 15 == 0) {
            level.sendParticles(ParticleTypes.BUBBLE,
                    fishingWaterPos.getX() + 0.5, fishingWaterPos.getY() + 0.95, fishingWaterPos.getZ() + 0.5,
                    3, 0.2, 0.05, 0.2, 0.01);
        }
        if (fishingTicks >= 65) {
            fishingTicks = 0;
            servant.swing(InteractionHand.MAIN_HAND);
            level.playSound(null, servant.blockPosition(), SoundEvents.FISHING_BOBBER_SPLASH, SoundSource.NEUTRAL, 0.75f, 1.0f);
            level.sendParticles(ParticleTypes.SPLASH,
                    fishingWaterPos.getX() + 0.5, fishingWaterPos.getY() + 0.95, fishingWaterPos.getZ() + 0.5,
                    8, 0.25, 0.1, 0.25, 0.05);

            LootTable lootTable = level.getServer().reloadableRegistries().getLootTable(BuiltInLootTables.FISHING);
            LootParams params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(fishingWaterPos))
                    .withParameter(LootContextParams.TOOL, rod)
                    .withParameter(LootContextParams.THIS_ENTITY, servant)
                    .create(LootContextParamSets.FISHING);
            List<ItemStack> catches = lootTable.getRandomItems(params);
            for (ItemStack drop : catches) {
                int before = drop.getCount();
                ItemStack rem = inv.insertStack(drop);
                servant.incrementItemsCollected(before - rem.getCount());
                if (!rem.isEmpty()) {
                    Block.popResource(level, servant.blockPosition().above(), rem);
                }
            }
            if (rod.isDamageableItem()) {
                rod.hurtAndBreak(1, servant, EquipmentSlot.MAINHAND);
            }
        }
        servant.setStatusMessage("Fishing " + itemName + prog);
        return true;
    }

    private @Nullable BlockPos[] findFishingShoreSpot(ServerLevel level, BlockPos center) {
        BlockPos[] fallback = null;
        int pathChecks = 0;
        for (int r = 1; r <= WIDE_SCAN_RADIUS; r++) {
            int dyLimit = Math.min(12, r + 4);
            for (int dy = -dyLimit; dy <= dyLimit; dy++) {
                int y = center.getY() + dy;
                if (y < level.getMinBuildHeight() + 1 || y >= level.getMaxBuildHeight() - 2) continue;
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                        BlockPos stand = new BlockPos(center.getX() + dx, y, center.getZ() + dz);
                        if (!level.isLoaded(stand) || isRecentlySkipped(stand, level.getGameTime())) continue;
                        BlockPos water = findAdjacentOpenWater(level, stand);
                        if (water == null) continue;
                        if (pathChecks < 16) {
                            pathChecks++;
                            if (!isReachableForWork(stand, 1.8)) continue;
                        }
                        if (countWaterNeighbors(level, water) >= 2) {
                            return new BlockPos[]{stand.immutable(), water.immutable()};
                        }
                        if (fallback == null) {
                            fallback = new BlockPos[]{stand.immutable(), water.immutable()};
                        }
                    }
                }
            }
        }
        return fallback;
    }

    private boolean isValidShoreSpot(ServerLevel level, @Nullable BlockPos stand, @Nullable BlockPos water) {
        if (stand == null || water == null) return false;
        BlockState feet = level.getBlockState(stand);
        BlockState head = level.getBlockState(stand.above());
        BlockState below = level.getBlockState(stand.below());
        if (!feet.canBeReplaced() || !feet.getFluidState().isEmpty() || !head.isAir()) return false;
        if (below.isAir() || !below.getFluidState().isEmpty()) return false;
        return level.getBlockState(water).is(Blocks.WATER) && level.getBlockState(water.above()).isAir();
    }

    private @Nullable BlockPos findAdjacentOpenWater(ServerLevel level, BlockPos stand) {
        BlockState feet = level.getBlockState(stand);
        BlockState head = level.getBlockState(stand.above());
        BlockState below = level.getBlockState(stand.below());
        if (!feet.canBeReplaced() || !feet.getFluidState().isEmpty() || !head.isAir()) return null;
        if (below.isAir() || !below.getFluidState().isEmpty()) return null;

        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos lowerWater = stand.below().relative(d);
            if (level.getBlockState(lowerWater).is(Blocks.WATER)
                    && level.getBlockState(lowerWater.above()).isAir()) {
                return lowerWater;
            }
            BlockPos sameWater = stand.relative(d);
            if (level.getBlockState(sameWater).is(Blocks.WATER)
                    && level.getBlockState(sameWater.above()).isAir()) {
                return sameWater;
            }
        }
        return null;
    }

    private static int countWaterNeighbors(ServerLevel level, BlockPos waterPos) {
        int count = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (level.getBlockState(waterPos.relative(d)).is(Blocks.WATER)) count++;
        }
        return count;
    }

    private BlockPos getTreeBaseGround(ServerLevel level, BlockPos logPos) {
        BlockPos cur = logPos;
        int steps = 0;
        // Walk down through logs AND open air below felled upper trunks to find standable ground beneath the tree
        while (steps < 12 && cur.getY() > level.getMinBuildHeight() + 1) {
            BlockPos below = cur.below();
            BlockState belowState = level.getBlockState(below);
            if (belowState.is(BlockTags.LOGS) || belowState.isAir() || belowState.canBeReplaced()) {
                cur = below;
                steps++;
            } else {
                break;
            }
        }
        return cur;
    }

    private boolean isReachableForWork(BlockPos target, double directReach) {
        BlockPos sPos = servant.blockPosition();
        if (servant.level() instanceof ServerLevel sLevel && sLevel.getBlockState(target).is(BlockTags.LOGS)) {
            double horizSq = (sPos.getX() - target.getX()) * (sPos.getX() - target.getX())
                    + (sPos.getZ() - target.getZ()) * (sPos.getZ() - target.getZ());
            int dy = target.getY() - sPos.getY();
            if (horizSq <= directReach * directReach && dy >= -3 && dy <= 6) {
                return true;
            }
            BlockPos baseLog = getTreeBaseGround(sLevel, target);
            Path basePath = createSteppedPath(sLevel, baseLog);
            if (basePath != null && basePath.canReach()) return true;
            BlockPos app = findWalkableApproachBlock(sLevel, baseLog);
            if (app != null) {
                Path appPath = servant.getNavigation().createPath(app, 0);
                return appPath != null && appPath.canReach();
            }
            return false;
        }
        int vertDiff = Math.abs(target.getY() - sPos.getY());
        if (sPos.distSqr(target) <= directReach * directReach && vertDiff <= 3) {
            return true;
        }
        if (servant.level() instanceof ServerLevel sLevel) {
            Path p = createSteppedPath(sLevel, target);
            if (p != null && p.canReach()) return true;
            BlockPos app = findWalkableApproachBlock(sLevel, target);
            if (app != null) {
                Path appPath = servant.getNavigation().createPath(app, 0);
                return appPath != null && appPath.canReach();
            }
        }
        return false;
    }

    private @Nullable Path createSteppedPath(ServerLevel level, BlockPos target) {
        BlockPos sPos = servant.blockPosition();
        double dist = Math.sqrt(sPos.distSqr(target));
        if (dist <= 32.0) {
            return servant.getNavigation().createPath(target, 1);
        }
        // Long range > 32 blocks: pick surface waypoint 28 blocks along vector toward target
        double scale = 28.0 / dist;
        BlockPos rawMid = new BlockPos(
                (int) Math.round(sPos.getX() + (target.getX() - sPos.getX()) * scale),
                target.getY(),
                (int) Math.round(sPos.getZ() + (target.getZ() - sPos.getZ()) * scale)
        );
        BlockPos surf = findSurfacePos(level, rawMid);
        BlockPos wp = surf != null ? surf.above() : rawMid;
        return servant.getNavigation().createPath(wp, 1);
    }

    private @Nullable BlockPos findWalkableApproachBlock(ServerLevel level, BlockPos target) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    BlockPos cand = target.offset(dx, dy, dz);
                    if (level.getBlockState(cand).canBeReplaced()
                            && level.getBlockState(cand.above()).isAir()
                            && !level.getBlockState(cand.below()).isAir()
                            && level.getBlockState(cand.below()).getFluidState().isEmpty()) {
                        double d = cand.distSqr(servant.blockPosition());
                        if (d < bestDist) {
                            bestDist = d;
                            best = cand.immutable();
                        }
                    }
                }
            }
        }
        return best;
    }

    private static String mobForDropItem(Item item) {
        if (item == Items.ROTTEN_FLESH) return "minecraft:zombie";
        if (item == Items.BONE || item == Items.ARROW) return "minecraft:skeleton";
        if (item == Items.STRING || item == Items.SPIDER_EYE) return "minecraft:spider";
        if (item == Items.GUNPOWDER) return "minecraft:creeper";
        if (item == Items.ENDER_PEARL) return "minecraft:enderman";
        if (item == Items.LEATHER || item == Items.BEEF) return "minecraft:cow";
        if (item == Items.PORKCHOP) return "minecraft:pig";
        if (item == Items.MUTTON || item == Items.WHITE_WOOL) return "minecraft:sheep";
        if (item == Items.FEATHER || item == Items.CHICKEN) return "minecraft:chicken";
        if (item == Items.SLIME_BALL) return "minecraft:slime";
        return "";
    }
}
