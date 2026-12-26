package com.servantmod.entity;

import com.servantmod.data.ServantWorldData;
import com.servantmod.task.CustomCommandParser;
import com.servantmod.task.ServantTask;
import com.servantmod.task.ServantTaskExecutor;
import com.servantmod.task.ServantTaskType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Autonomous personal Servant entity (NeoForge 1.21.1) capable of gathering/mining/crafting any item,
 * building and operating functional farms, guarding, hunting, and executing natural-language orders.
 */
public class ServantEntity extends PathfinderMob implements OwnableEntity {
    private static final EntityDataAccessor<Optional<UUID>> DATA_OWNER_UUID =
            SynchedEntityData.defineId(ServantEntity.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final EntityDataAccessor<String> DATA_SERVANT_NAME =
            SynchedEntityData.defineId(ServantEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_STATUS_MSG =
            SynchedEntityData.defineId(ServantEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_SERVANT_NUMBER =
            SynchedEntityData.defineId(ServantEntity.class, EntityDataSerializers.INT);

    private final ServantInventory inventory = new ServantInventory(this);
    private final Deque<ServantTask> taskQueue = new ArrayDeque<>();
    private final ServantTaskExecutor executor = new ServantTaskExecutor(this);

    private ServantTask currentTask = ServantTask.idle();
    private @Nullable BlockPos homePos;
    private @Nullable BlockPos workPos;
    private @Nullable BlockPos storagePos;

    private int blocksMined = 0;
    private int blocksPlaced = 0;
    private int itemsCollected = 0;
    private int mobsDefeated = 0;
    private int syncTickCounter = 0;
    private int eatCooldown = 0;

    public ServantEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
        if (this.getNavigation() instanceof GroundPathNavigation nav) {
            nav.setCanOpenDoors(true);
            nav.setCanFloat(true);
        }
    }

    public static AttributeSupplier.Builder createAttributes() {
        return createMobAttributes()
                .add(Attributes.MAX_HEALTH, 30.0)
                .add(Attributes.MOVEMENT_SPEED, 0.34)
                .add(Attributes.ATTACK_DAMAGE, 4.0)
                .add(Attributes.FOLLOW_RANGE, 40.0)
                .add(Attributes.ARMOR, 2.0);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_OWNER_UUID, Optional.empty());
        builder.define(DATA_SERVANT_NAME, "Servant");
        builder.define(DATA_STATUS_MSG, "Waiting for orders");
        builder.define(DATA_SERVANT_NUMBER, 1);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new OpenDoorGoal(this, true));
        this.goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 8.0F));
        this.goalSelector.addGoal(8, new RandomLookAroundGoal(this));
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public @Nullable UUID getOwnerUUID() {
        return this.entityData.get(DATA_OWNER_UUID).orElse(null);
    }

    public void setOwner(Player player) {
        this.entityData.set(DATA_OWNER_UUID, Optional.of(player.getUUID()));
    }

    public void setOwnerUuid(@Nullable UUID uuid) {
        this.entityData.set(DATA_OWNER_UUID, Optional.ofNullable(uuid));
    }

    public @Nullable UUID getOwnerUuid() {
        return getOwnerUUID();
    }

    public boolean isOwnedBy(@Nullable LivingEntity entity) {
        if (entity == null) return false;
        UUID owner = getOwnerUUID();
        return owner != null && owner.equals(entity.getUUID());
    }

    public String getServantName() {
        return this.entityData.get(DATA_SERVANT_NAME);
    }

    public void setServantName(String name) {
        String clean = (name == null || name.isBlank()) ? "Servant " + getServantNumber() : name.trim();
        if (clean.length() > 32) clean = clean.substring(0, 32);
        this.entityData.set(DATA_SERVANT_NAME, clean);
        this.setCustomName(Component.literal(clean));
        this.setCustomNameVisible(true);
        markWorldDataDirty();
    }

    public int getServantNumber() {
        return this.entityData.get(DATA_SERVANT_NUMBER);
    }

    public void setServantNumber(int number) {
        this.entityData.set(DATA_SERVANT_NUMBER, Math.max(1, number));
    }

    public String getStatusMessage() {
        return this.entityData.get(DATA_STATUS_MSG);
    }

    public void setStatusMessage(String msg) {
        String clean = msg == null ? "" : msg;
        if (clean.length() > 96) clean = clean.substring(0, 96);
        this.entityData.set(DATA_STATUS_MSG, clean);
    }

    public ServantInventory getInventory() {
        return inventory;
    }

    public ServantTask getCurrentTask() {
        return currentTask;
    }

    public List<ServantTask> getQueuedTasks() {
        return new ArrayList<>(taskQueue);
    }

    public @Nullable BlockPos getHomePos() {
        return homePos;
    }

    public void setHomePos(@Nullable BlockPos homePos) {
        this.homePos = homePos;
    }

    public @Nullable BlockPos getWorkPos() {
        return workPos;
    }

    public void setWorkPos(@Nullable BlockPos workPos) {
        this.workPos = workPos;
    }

    public @Nullable BlockPos getStoragePos() {
        return storagePos;
    }

    public void setStoragePos(@Nullable BlockPos storagePos) {
        this.storagePos = storagePos;
        markWorldDataDirty();
    }

    public int getBlocksMined() { return blocksMined; }
    public int getBlocksPlaced() { return blocksPlaced; }
    public int getItemsCollected() { return itemsCollected; }
    public int getMobsDefeated() { return mobsDefeated; }

    public void incrementBlocksMined() { blocksMined++; }
    public void incrementBlocksPlaced() { blocksPlaced++; }
    public void incrementItemsCollected(int count) { itemsCollected += Math.max(0, count); }
    public void incrementMobsDefeated() { mobsDefeated++; }

    public void assignTask(ServantTask task, boolean clearQueue) {
        if (clearQueue) {
            taskQueue.clear();
        }
        this.currentTask = task.copy();
        if (task.getTargetPos() != null) {
            this.workPos = task.getTargetPos();
        }
        executor.onTaskChanged();
        setStatusMessage("Starting: " + this.currentTask.describeShort());
        markWorldDataDirty();
    }

    public void assignTaskList(List<ServantTask> tasks, boolean replaceAll) {
        if (tasks.isEmpty()) return;
        if (replaceAll) {
            taskQueue.clear();
            this.currentTask = tasks.get(0).copy();
            if (this.currentTask.getTargetPos() != null) {
                this.workPos = this.currentTask.getTargetPos();
            }
            for (int i = 1; i < tasks.size(); i++) {
                taskQueue.addLast(tasks.get(i).copy());
            }
        } else {
            if (this.currentTask.getType() == ServantTaskType.IDLE) {
                this.currentTask = tasks.get(0).copy();
                for (int i = 1; i < tasks.size(); i++) {
                    taskQueue.addLast(tasks.get(i).copy());
                }
            } else {
                for (ServantTask t : tasks) {
                    taskQueue.addLast(t.copy());
                }
            }
        }
        executor.onTaskChanged();
        setStatusMessage("Starting: " + this.currentTask.describeShort());
        markWorldDataDirty();
    }

    public void pushInterruptTask(ServantTask subTask) {
        if (this.currentTask.getType() != ServantTaskType.IDLE) {
            taskQueue.addFirst(this.currentTask.copy());
        }
        this.currentTask = subTask.copy();
        executor.onTaskChanged();
    }

    public void advanceQueue() {
        if (!taskQueue.isEmpty()) {
            this.currentTask = taskQueue.removeFirst();
            if (this.currentTask.getTargetPos() != null) {
                this.workPos = this.currentTask.getTargetPos();
            }
            setStatusMessage("Next: " + this.currentTask.describeShort());
        } else {
            String doneNote = currentTask.getType() == ServantTaskType.IDLE
                    ? "Waiting for orders"
                    : "Completed: " + currentTask.describeShort();
            this.currentTask = ServantTask.idle();
            setStatusMessage(doneNote);
            notifyOwner(doneNote);
        }
        executor.onTaskChanged();
        markWorldDataDirty();
    }

    public void notifyOwner(String message) {
        if (level() instanceof ServerLevel serverLevel) {
            UUID ownerId = getOwnerUUID();
            if (ownerId != null) {
                Player player = serverLevel.getServer().getPlayerList().getPlayer(ownerId);
                if (player != null) {
                    player.displayClientMessage(Component.literal("[" + getServantName() + "] " + message), false);
                }
            }
        }
    }

    public boolean issueFreeformCommand(String commandText, BlockPos fallbackOrigin) {
        List<ServantTask> parsed = CustomCommandParser.parse(commandText, fallbackOrigin);
        if (parsed.isEmpty()) {
            setStatusMessage("Could not understand: \"" + commandText + "\"");
            return false;
        }
        assignTaskList(parsed, true);
        return true;
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (!(this.level() instanceof ServerLevel level)) return;

        if (this.tickCount % 5 == 0) {
            pickupNearbyItems(level);
        }

        if (this.tickCount % 20 == 0) {
            autoEquipArmor();
            tryEatOrRegen();
        }

        executor.tick(level);

        syncTickCounter++;
        if (syncTickCounter >= 20) {
            syncTickCounter = 0;
            markWorldDataDirty();
        }
    }

    private void pickupNearbyItems(ServerLevel level) {
        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, this.getBoundingBox().inflate(2.2, 1.5, 2.2));
        for (ItemEntity itemEntity : drops) {
            if (!itemEntity.isAlive() || itemEntity.hasPickUpDelay()) continue;
            ItemStack stack = itemEntity.getItem();
            if (stack.isEmpty()) continue;
            int before = stack.getCount();
            ItemStack remainder = inventory.insertStack(stack);
            int picked = before - remainder.getCount();
            if (picked > 0) {
                incrementItemsCollected(picked);
                if (remainder.isEmpty()) {
                    itemEntity.discard();
                } else {
                    itemEntity.setItem(remainder);
                }
            }
        }
    }

    private void tryEatOrRegen() {
        if (eatCooldown > 0) {
            eatCooldown--;
            return;
        }
        if (getHealth() >= getMaxHealth()) return;

        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;
            FoodProperties food = stack.get(DataComponents.FOOD);
            if (food != null && !stack.is(Items.ROTTEN_FLESH) && !stack.is(Items.SPIDER_EYE) && !stack.is(Items.POISONOUS_POTATO)) {
                stack.shrink(1);
                if (stack.isEmpty()) inventory.setItem(i, ItemStack.EMPTY);
                this.heal(Math.max(2.0f, food.nutrition()));
                this.playSound(SoundEvents.GENERIC_EAT, 0.6f, 1.0f);
                eatCooldown = 3;
                inventory.setChanged();
                return;
            }
        }
        if (this.getLastHurtByMob() == null && this.tickCount % 100 == 0) {
            this.heal(0.5f);
        }
    }

    public void autoEquipArmor() {
        equipBestSlot(EquipmentSlot.HEAD, ItemTags.HEAD_ARMOR);
        equipBestSlot(EquipmentSlot.CHEST, ItemTags.CHEST_ARMOR);
        equipBestSlot(EquipmentSlot.LEGS, ItemTags.LEG_ARMOR);
        equipBestSlot(EquipmentSlot.FEET, ItemTags.FOOT_ARMOR);
    }

    private void equipBestSlot(EquipmentSlot slot, net.minecraft.tags.TagKey<net.minecraft.world.item.Item> tag) {
        if (!getItemBySlot(slot).isEmpty()) return;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty() && stack.is(tag)) {
                setItemSlot(slot, stack.copyWithCount(1));
                stack.shrink(1);
                if (stack.isEmpty()) inventory.setItem(i, ItemStack.EMPTY);
                inventory.setChanged();
                return;
            }
        }
    }

    public boolean hasToolMatching(java.util.function.Predicate<ItemStack> predicate) {
        if (predicate.test(getMainHandItem())) return true;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack s = inventory.getItem(i);
            if (!s.isEmpty() && predicate.test(s)) return true;
        }
        return false;
    }

    public ItemStack equipSpecificTool(java.util.function.Predicate<ItemStack> predicate) {
        ItemStack current = getMainHandItem();
        if (!current.isEmpty() && predicate.test(current)) {
            return current;
        }
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack candidate = inventory.getItem(i);
            if (!candidate.isEmpty() && predicate.test(candidate)) {
                ItemStack prevHeld = current.copy();
                ItemStack chosen = candidate.copy();
                inventory.setItem(i, prevHeld);
                setItemSlot(EquipmentSlot.MAINHAND, chosen);
                return chosen;
            }
        }
        return current;
    }

    public ItemStack equipBestToolFor(@Nullable BlockState targetState, boolean forCombat) {
        ItemStack current = getMainHandItem();
        double bestScore = scoreTool(current, targetState, forCombat);
        int bestSlot = -1;

        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack candidate = inventory.getItem(i);
            if (candidate.isEmpty()) continue;
            double score = scoreTool(candidate, targetState, forCombat);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        if (bestSlot >= 0) {
            ItemStack prevHeld = getMainHandItem().copy();
            ItemStack chosen = inventory.getItem(bestSlot).copy();
            inventory.setItem(bestSlot, prevHeld);
            setItemSlot(EquipmentSlot.MAINHAND, chosen);
            return chosen;
        }
        return getMainHandItem();
    }

    private static double scoreTool(ItemStack stack, @Nullable BlockState state, boolean forCombat) {
        if (stack.isEmpty()) return 0.5;
        boolean isFishingRod = stack.is(Items.FISHING_ROD);
        boolean isShears = stack.is(Items.SHEARS);
        boolean isRanged = stack.is(Items.BOW) || stack.is(Items.CROSSBOW);
        boolean isToolOrWeapon = stack.has(DataComponents.TOOL)
                || stack.is(ItemTags.SWORDS)
                || stack.is(ItemTags.AXES)
                || stack.is(ItemTags.PICKAXES)
                || stack.is(ItemTags.SHOVELS)
                || stack.is(ItemTags.HOES)
                || isFishingRod
                || isShears
                || isRanged;
        if (!isToolOrWeapon) return 0.0;

        if (forCombat) {
            if (stack.is(ItemTags.SWORDS)) return 20.0 + materialRank(stack);
            if (stack.is(ItemTags.AXES)) return 16.0 + materialRank(stack);
            if (stack.is(ItemTags.PICKAXES)) return 8.0 + materialRank(stack);
            if (isFishingRod || isShears) return 0.4;
            return 1.0;
        }
        if (state != null) {
            return stack.getDestroySpeed(state) + (stack.isCorrectToolForDrops(state) ? 10.0 : 0.0);
        }
        if (isFishingRod || isShears) return 1.5;
        return 1.0;
    }

    private static double materialRank(ItemStack stack) {
        String path = stack.getItem().toString();
        if (path.contains("netherite")) return 5;
        if (path.contains("diamond")) return 4;
        if (path.contains("iron")) return 3;
        if (path.contains("stone")) return 2;
        return 1;
    }

    public void onInventoryModified() {
        autoEquipArmor();
        markWorldDataDirty();
    }

    public void markWorldDataDirty() {
        if (level() instanceof ServerLevel serverLevel) {
            ServantWorldData.get(serverLevel.getServer()).updateFromEntity(this);
        }
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (!level().isClientSide() && player instanceof ServerPlayer serverPlayer) {
            if (!isOwnedBy(player)) {
                player.displayClientMessage(Component.literal("This Servant belongs to another player."), true);
                return InteractionResult.FAIL;
            }
            if (player.getItemInHand(hand).getItem() instanceof com.servantmod.item.ServantControllerItem) {
                com.servantmod.network.ModNetworking.sendServantSyncToPlayer(serverPlayer, this.getUUID());
                return InteractionResult.SUCCESS;
            }
            if (player.isShiftKeyDown()) {
                player.openMenu(new SimpleMenuProvider(
                        (id, playerInv, p) -> ChestMenu.threeRows(id, playerInv, this.inventory),
                        Component.literal(getServantName() + " Inventory")
                ));
                return InteractionResult.SUCCESS;
            }
            com.servantmod.network.ModNetworking.sendServantSyncToPlayer(serverPlayer, this.getUUID());
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.sidedSuccess(level().isClientSide());
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (source.getEntity() instanceof Player p && isOwnedBy(p) && !p.isShiftKeyDown()) {
            return false;
        }
        boolean hurt = super.hurt(source, amount);
        if (hurt && source.getEntity() instanceof LivingEntity attacker && !isOwnedBy(attacker)) {
            if (!(attacker instanceof ServantEntity other && other.getOwnerUUID() != null && other.getOwnerUUID().equals(getOwnerUUID()))) {
                this.setTarget(attacker);
            }
        }
        return hurt;
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
        super.dropCustomDeathLoot(level, source, recentlyHit);
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty()) {
                this.spawnAtLocation(stack);
                inventory.setItem(i, ItemStack.EMPTY);
            }
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack eq = getItemBySlot(slot);
            if (!eq.isEmpty()) {
                this.spawnAtLocation(eq);
                setItemSlot(slot, ItemStack.EMPTY);
            }
        }
    }

    @Override
    public void die(DamageSource source) {
        if (!level().isClientSide() && level() instanceof ServerLevel serverLevel) {
            notifyOwner("has fallen (" + source.getLocalizedDeathMessage(this).getString() + ")");
            ServantWorldData.get(serverLevel.getServer()).removeServant(this.getUUID());
        }
        super.die(source);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        UUID owner = getOwnerUUID();
        if (owner != null) {
            tag.putUUID("Owner", owner);
        }
        tag.putInt("ServantNumber", getServantNumber());
        tag.putString("ServantName", getServantName());
        tag.putString("StatusMessage", getStatusMessage());
        if (homePos != null) tag.put("HomePos", NbtUtils.writeBlockPos(homePos));
        if (workPos != null) tag.put("WorkPos", NbtUtils.writeBlockPos(workPos));
        if (storagePos != null) tag.put("StoragePos", NbtUtils.writeBlockPos(storagePos));
        tag.putInt("StatBlocksMined", blocksMined);
        tag.putInt("StatBlocksPlaced", blocksPlaced);
        tag.putInt("StatItemsCollected", itemsCollected);
        tag.putInt("StatMobsDefeated", mobsDefeated);

        tag.put("Backpack", inventory.save(this.registryAccess()));
        tag.put("CurrentTask", currentTask.save());

        ListTag qList = new ListTag();
        for (ServantTask t : taskQueue) {
            qList.add(t.save());
        }
        tag.put("TaskQueue", qList);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID("Owner")) {
            setOwnerUuid(tag.getUUID("Owner"));
        } else {
            setOwnerUuid(null);
        }

        setServantNumber(tag.contains("ServantNumber") ? tag.getInt("ServantNumber") : 1);
        setServantName(tag.contains("ServantName") ? tag.getString("ServantName") : "Servant " + getServantNumber());
        setStatusMessage(tag.contains("StatusMessage") ? tag.getString("StatusMessage") : "Waiting for orders");
        this.homePos = NbtUtils.readBlockPos(tag, "HomePos").orElse(null);
        this.workPos = NbtUtils.readBlockPos(tag, "WorkPos").orElse(null);
        this.storagePos = NbtUtils.readBlockPos(tag, "StoragePos").orElse(null);
        this.blocksMined = tag.getInt("StatBlocksMined");
        this.blocksPlaced = tag.getInt("StatBlocksPlaced");
        this.itemsCollected = tag.getInt("StatItemsCollected");
        this.mobsDefeated = tag.getInt("StatMobsDefeated");

        if (tag.contains("Backpack", Tag.TAG_COMPOUND)) {
            inventory.load(tag.getCompound("Backpack"), this.registryAccess());
        }
        this.currentTask = ServantTask.load(tag.getCompound("CurrentTask"));

        taskQueue.clear();
        ListTag qList = tag.getList("TaskQueue", Tag.TAG_COMPOUND);
        for (int i = 0; i < qList.size(); i++) {
            taskQueue.addLast(ServantTask.load(qList.getCompound(i)));
        }
        executor.onTaskChanged();
    }
}
