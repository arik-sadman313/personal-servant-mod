package com.servantmod.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.servantmod.network.ClientboundServantListPayload;
import com.servantmod.network.ServantSnapshot;
import com.servantmod.network.ServerboundServantCommandPayload;
import com.servantmod.network.ServerboundServantCommandPayload.Action;
import com.servantmod.task.FarmBlueprint;
import com.servantmod.task.FarmBlueprints;
import com.servantmod.task.FarmType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Interactive Servant Controller Screen.
 * Lists all player Servants ("Servant 1", "Servant 2", ...) on the left and displays
 * live work progress, custom command input, item gathering, farm blueprints, guard modes,
 * and inventory/chest logistics on the right.
 */
public class ServantControllerScreen extends Screen {
    private static final int SIDEBAR_W = 124;
    private static final int ROW_H = 30;

    private List<ServantSnapshot> servants = new ArrayList<>();
    private @Nullable UUID selectedUuid;
    private BlockPos playerPos = BlockPos.ZERO;
    private BlockPos lookedAtPos = BlockPos.ZERO;
    private boolean lookedAtIsStorage = false;

    private int activeTab = 0; // 0=Orders, 1=Items, 2=Farms, 3=Guard, 4=Stats
    private int scrollOffset = 0;
    private int refreshTicks = 0;

    // Persistent form state across live sync refreshes
    private String draftRename = "";
    private String draftCommand = "";
    private String draftItem = "oak_log";
    private String draftQty = "64";
    private String draftHuntMob = "zombie";
    private boolean deliverToMe = false;
    private boolean storeInChest = false;
    private FarmType selectedFarm = FarmType.ZOMBIE_FARM;
    private boolean autoGatherMaterials = true;
    private boolean buildAtLookedAt = false;
    private int guardRadius = 16;
    private boolean attackNeutrals = false;

    private @Nullable EditBox renameBox;
    private @Nullable EditBox commandBox;
    private @Nullable EditBox itemBox;
    private @Nullable EditBox qtyBox;
    private @Nullable EditBox huntBox;

    private int panelX, panelY, panelW, panelH;
    private int listX, listY, listH;
    private int detailX, detailY, detailW;

    public ServantControllerScreen(ClientboundServantListPayload initial) {
        super(Component.translatable("gui.servantmod.controller.title"));
        applyPayload(initial, true);
    }

    public void updateData(ClientboundServantListPayload payload) {
        boolean selectionChanged = false;
        if (selectedUuid == null && !payload.servants().isEmpty()) {
            selectionChanged = true;
        }
        applyPayload(payload, selectionChanged);
        if (selectionChanged) {
            rebuildWidgets();
        }
    }

    private void applyPayload(ClientboundServantListPayload payload, boolean syncDraftRename) {
        this.servants = new ArrayList<>(payload.servants());
        this.playerPos = payload.playerPos();
        this.lookedAtPos = payload.lookedAtPos();
        this.lookedAtIsStorage = payload.lookedAtIsStorage();

        if (payload.focusServantUuid().isPresent()) {
            UUID focus = payload.focusServantUuid().get();
            if (!focus.equals(this.selectedUuid)) {
                this.selectedUuid = focus;
                syncDraftRename = true;
            }
        }
        if (selectedUuid == null && !servants.isEmpty()) {
            selectedUuid = servants.get(0).servantUuid();
            syncDraftRename = true;
        } else if (selectedUuid != null && getSelected() == null && !servants.isEmpty()) {
            selectedUuid = servants.get(0).servantUuid();
            syncDraftRename = true;
        }

        if (syncDraftRename) {
            ServantSnapshot sel = getSelected();
            if (sel != null) {
                draftRename = sel.name();
                if (renameBox != null) renameBox.setValue(draftRename);
            }
        }
    }

    private @Nullable ServantSnapshot getSelected() {
        if (selectedUuid == null) return null;
        for (ServantSnapshot s : servants) {
            if (s.servantUuid().equals(selectedUuid)) return s;
        }
        return null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        refreshTicks++;
        if (refreshTicks >= 15) {
            refreshTicks = 0;
            PacketDistributor.sendToServer(ServerboundServantCommandPayload.requestRefresh());
        }
    }

    @Override
    protected void init() {
        super.init();
        panelW = Math.min(448, this.width - 16);
        panelH = Math.min(276, this.height - 16);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;

        listX = panelX + 6;
        listY = panelY + 26;
        listH = panelH - 32;

        detailX = panelX + SIDEBAR_W + 12;
        detailY = panelY + 26;
        detailW = panelW - SIDEBAR_W - 18;

        // Header buttons
        addRenderableWidget(Button.builder(Component.literal("Refresh"), b ->
                PacketDistributor.sendToServer(ServerboundServantCommandPayload.requestRefresh()))
                .bounds(panelX + panelW - 76, panelY + 4, 50, 16).build());

        addRenderableWidget(Button.builder(Component.literal("X"), b -> onClose())
                .bounds(panelX + panelW - 22, panelY + 4, 16, 16).build());

        ServantSnapshot sel = getSelected();
        if (sel == null) return;

        // Servant rename & quick controls
        renameBox = new EditBox(this.font, detailX + 4, detailY + 4, 110, 16, Component.literal("Name"));
        renameBox.setMaxLength(32);
        renameBox.setValue(draftRename.isEmpty() ? sel.name() : draftRename);
        renameBox.setResponder(v -> draftRename = v);
        addRenderableWidget(renameBox);

        addRenderableWidget(Button.builder(Component.literal("Rename"), b -> {
            String newName = renameBox != null ? renameBox.getValue().trim() : sel.name();
            if (!newName.isEmpty()) {
                sendCommand(Action.RENAME, sel.servantUuid(), newName, BlockPos.ZERO, 0, false, false);
            }
        }).bounds(detailX + 118, detailY + 4, 48, 16).build());

        int quickY = detailY + 46;
        int qW = (detailW - 17) / 4;
        addRenderableWidget(Button.builder(Component.literal("Stop"), b ->
                sendSimple(Action.SET_IDLE, sel.servantUuid())).bounds(detailX + 4, quickY, qW, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Follow"), b ->
                sendSimple(Action.SET_FOLLOW, sel.servantUuid())).bounds(detailX + 4 + (qW + 3), quickY, qW, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Recall"), b ->
                sendSimple(Action.RECALL_HERE, sel.servantUuid())).bounds(detailX + 4 + 2 * (qW + 3), quickY, qW, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Backpack"), b ->
                sendSimple(Action.OPEN_INVENTORY, sel.servantUuid())).bounds(detailX + 4 + 3 * (qW + 3), quickY, qW, 16).build());

        // 5 Mode Tabs
        int tabY = detailY + 68;
        String[] tabNames = {"Orders", "Get Items", "Build Farm", "Guard/Hunt", "Progress"};
        int tabW = (detailW - 8 - 8) / 5;
        for (int i = 0; i < tabNames.length; i++) {
            final int tabIdx = i;
            String label = (i == activeTab) ? "[" + tabNames[i] + "]" : tabNames[i];
            addRenderableWidget(Button.builder(Component.literal(label), b -> {
                activeTab = tabIdx;
                rebuildWidgets();
            }).bounds(detailX + 4 + i * (tabW + 2), tabY, tabW, 18).build());
        }

        int bodyX = detailX + 4;
        int bodyY = tabY + 22;
        int bodyW = detailW - 8;

        switch (activeTab) {
            case 0 -> initOrdersTab(sel, bodyX, bodyY, bodyW);
            case 1 -> initItemsTab(sel, bodyX, bodyY, bodyW);
            case 2 -> initFarmsTab(sel, bodyX, bodyY, bodyW);
            case 3 -> initGuardTab(sel, bodyX, bodyY, bodyW);
            case 4 -> initProgressTab(sel, bodyX, bodyY, bodyW);
        }
    }

    private void initOrdersTab(ServantSnapshot sel, int bx, int by, int bw) {
        commandBox = new EditBox(this.font, bx, by + 12, bw - 54, 18, Component.literal("Command"));
        commandBox.setMaxLength(120);
        commandBox.setValue(draftCommand);
        commandBox.setResponder(v -> draftCommand = v);
        commandBox.setHint(Component.literal("e.g. get 64 oak logs, build zombie farm, guard 20"));
        addRenderableWidget(commandBox);

        addRenderableWidget(Button.builder(Component.literal("Run"), b -> executeFreeformCommand(sel))
                .bounds(bx + bw - 50, by + 12, 50, 18).build());

        int half = (bw - 4) / 2;
        addPresetButton(bx, by + 38, half, "Build Zombie Farm", sel, "build zombie farm");
        addPresetButton(bx + half + 4, by + 38, half, "Build Block Farm", sel, "build block farm");
        addPresetButton(bx, by + 58, half, "Build Crop Farm", sel, "build crop farm");
        addPresetButton(bx + half + 4, by + 58, half, "Work Nearest Farm", sel, "work farm");
        addPresetButton(bx, by + 78, half, "Get 64 Cobblestone", sel, "get 64 cobblestone");
        addPresetButton(bx + half + 4, by + 78, half, "Guard Here (16m)", sel, "guard 16");
    }

    private void addPresetButton(int x, int y, int w, String label, ServantSnapshot sel, String cmd) {
        addRenderableWidget(Button.builder(Component.literal(label), b ->
                sendCommand(Action.FREEFORM_COMMAND, sel.servantUuid(), cmd, BlockPos.ZERO, 0, false, false))
                .bounds(x, y, w, 18).build());
    }

    private void initItemsTab(ServantSnapshot sel, int bx, int by, int bw) {
        itemBox = new EditBox(this.font, bx, by + 12, bw - 62, 18, Component.literal("Item"));
        itemBox.setMaxLength(64);
        itemBox.setValue(draftItem);
        itemBox.setResponder(v -> draftItem = v);
        addRenderableWidget(itemBox);

        qtyBox = new EditBox(this.font, bx + bw - 58, by + 12, 58, 18, Component.literal("Qty"));
        qtyBox.setMaxLength(5);
        qtyBox.setValue(draftQty);
        qtyBox.setResponder(v -> draftQty = v);
        addRenderableWidget(qtyBox);

        int third = (bw - 6) / 3;
        addRenderableWidget(Button.builder(Component.literal("Deliver: " + (deliverToMe ? "ON" : "OFF")), b -> {
            deliverToMe = !deliverToMe;
            rebuildWidgets();
        }).bounds(bx, by + 35, third, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Chest: " + (storeInChest ? "ON" : "OFF")), b -> {
            storeInChest = !storeInChest;
            rebuildWidgets();
        }).bounds(bx + third + 3, by + 35, third, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Gather Now"), b -> {
            int count = parseQty(draftQty, 64);
            sendCommand(Action.SET_GATHER, sel.servantUuid(), draftItem, BlockPos.ZERO, count, deliverToMe, storeInChest);
        }).bounds(bx + 2 * (third + 3), by + 35, third, 18).build());

        // Quick item buttons
        String[][] quickItems = {
                {"Logs (Any)", "logs"}, {"Oak Log", "oak_log"}, {"Cobble", "cobblestone"}, {"Iron Ingot", "iron_ingot"},
                {"Coal", "coal"}, {"Dirt", "dirt"}, {"Sand", "sand"}, {"Fish", "fish"}
        };
        int chipW = (bw - 9) / 4;
        for (int i = 0; i < quickItems.length; i++) {
            int col = i % 4;
            int row = i / 4;
            String label = quickItems[i][0];
            String itemId = quickItems[i][1];
            addRenderableWidget(Button.builder(Component.literal(label), b -> {
                draftItem = itemId;
                if (itemBox != null) itemBox.setValue(itemId);
            }).bounds(bx + col * (chipW + 3), by + 62 + row * 20, chipW, 18).build());
        }
    }

    private void initFarmsTab(ServantSnapshot sel, int bx, int by, int bw) {
        FarmType[] types = FarmType.values();
        String[] shortNames = {"Zombie Farm", "Block Farm", "Crop Farm", "Sugar Cane", "Tree Farm", "Guard Tower"};
        int colW = (bw - 6) / 3;
        for (int i = 0; i < types.length; i++) {
            final FarmType ft = types[i];
            int col = i % 3;
            int row = i / 3;
            String label = (ft == selectedFarm ? "* " : "") + shortNames[i];
            addRenderableWidget(Button.builder(Component.literal(label), b -> {
                selectedFarm = ft;
                rebuildWidgets();
            }).bounds(bx + col * (colW + 3), by + row * 19, colW, 17).build());
        }

        int btnY = by + 98;
        int btnW = (bw - 9) / 4;
        addRenderableWidget(Button.builder(Component.literal("Gather: " + (autoGatherMaterials ? "ON" : "OFF")), b -> {
            autoGatherMaterials = !autoGatherMaterials;
            rebuildWidgets();
        }).bounds(bx, btnY, btnW, 18).build());

        addRenderableWidget(Button.builder(Component.literal(buildAtLookedAt ? "Site: Aim" : "Site: Me"), b -> {
            buildAtLookedAt = !buildAtLookedAt;
            rebuildWidgets();
        }).bounds(bx + btnW + 3, btnY, btnW, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Build Farm"), b -> {
            BlockPos site = buildAtLookedAt ? lookedAtPos.above() : BlockPos.ZERO;
            sendCommand(Action.SET_BUILD_FARM, sel.servantUuid(), selectedFarm.name(), site, 0, autoGatherMaterials, false);
        }).bounds(bx + 2 * (btnW + 3), btnY, btnW, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Work Farm"), b -> {
            BlockPos site = buildAtLookedAt ? lookedAtPos : playerPos;
            sendCommand(Action.SET_WORK_FARM, sel.servantUuid(), "", site, 20, true, false);
        }).bounds(bx + 3 * (btnW + 3), btnY, btnW, 18).build());
    }

    private void initGuardTab(ServantSnapshot sel, int bx, int by, int bw) {
        int third = (bw - 6) / 3;
        addRenderableWidget(Button.builder(Component.literal("Guard My Pos"), b ->
                sendCommand(Action.SET_GUARD, sel.servantUuid(), "", playerPos, guardRadius, true, attackNeutrals))
                .bounds(bx, by + 6, third, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Guard Current"), b ->
                sendCommand(Action.SET_GUARD, sel.servantUuid(), "", sel.pos(), guardRadius, true, attackNeutrals))
                .bounds(bx + third + 3, by + 6, third, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Follow & Guard"), b ->
                sendSimple(Action.SET_FOLLOW, sel.servantUuid()))
                .bounds(bx + 2 * (third + 3), by + 6, third, 18).build());

        int half = (bw - 4) / 2;
        addRenderableWidget(Button.builder(Component.literal("Radius: " + guardRadius + "m"), b -> {
            guardRadius = switch (guardRadius) {
                case 8 -> 16;
                case 16 -> 24;
                case 24 -> 32;
                default -> 8;
            };
            rebuildWidgets();
        }).bounds(bx, by + 28, half, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Neutrals: " + (attackNeutrals ? "ON" : "OFF")), b -> {
            attackNeutrals = !attackNeutrals;
            rebuildWidgets();
        }).bounds(bx + half + 4, by + 28, half, 18).build());

        huntBox = new EditBox(this.font, bx, by + 66, bw - 74, 18, Component.literal("Mob"));
        huntBox.setMaxLength(48);
        huntBox.setValue(draftHuntMob);
        huntBox.setResponder(v -> draftHuntMob = v);
        addRenderableWidget(huntBox);

        addRenderableWidget(Button.builder(Component.literal("Hunt Mobs"), b ->
                sendCommand(Action.SET_HUNT, sel.servantUuid(), draftHuntMob, playerPos, 0, deliverToMe, false))
                .bounds(bx + bw - 70, by + 66, 70, 18).build());
    }

    private void initProgressTab(ServantSnapshot sel, int bx, int by, int bw) {
        int btnY = by + 98;
        int btnW = (bw - 9) / 4;
        addRenderableWidget(Button.builder(Component.literal("Link Chest"), b -> {
            if (lookedAtIsStorage) {
                sendCommand(Action.LINK_STORAGE, sel.servantUuid(), "", lookedAtPos, 0, false, false);
            } else {
                sendCommand(Action.LINK_STORAGE, sel.servantUuid(), "", playerPos, 0, false, false);
            }
        }).bounds(bx, btnY, btnW, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Deposit All"), b ->
                sendSimple(Action.SET_DEPOSIT, sel.servantUuid())).bounds(bx + btnW + 3, btnY, btnW, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Clear 5m"), b ->
                sendCommand(Action.SET_CLEAR, sel.servantUuid(), "", playerPos, 5, false, false))
                .bounds(bx + 2 * (btnW + 3), btnY, btnW, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Backpack"), b ->
                sendSimple(Action.OPEN_INVENTORY, sel.servantUuid())).bounds(bx + 3 * (btnW + 3), btnY, btnW, 18).build());
    }

    private void executeFreeformCommand(ServantSnapshot sel) {
        String cmd = commandBox != null ? commandBox.getValue().trim() : draftCommand.trim();
        if (!cmd.isEmpty()) {
            sendCommand(Action.FREEFORM_COMMAND, sel.servantUuid(), cmd, BlockPos.ZERO, 0, false, false);
        }
    }

    private void sendSimple(Action action, UUID id) {
        PacketDistributor.sendToServer(ServerboundServantCommandPayload.simple(action, id));
    }

    private void sendCommand(Action action, UUID id, String text, BlockPos pos, int intVal, boolean f1, boolean f2) {
        PacketDistributor.sendToServer(new ServerboundServantCommandPayload(action, id, text, pos, intVal, f1, f2));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Outer dark panel + gold/slate border
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, 0xEE181E27);
        g.renderOutline(panelX, panelY, panelW, panelH, 0xFFD4A83A);

        // Header bar
        g.fill(panelX + 1, panelY + 1, panelX + panelW - 1, panelY + 23, 0xFF232C3A);
        g.drawString(this.font, "Servant Controller (" + servants.size() + ")", panelX + 10, panelY + 8, 0xFFF5D878);

        // Left sidebar background
        g.fill(listX, listY, listX + SIDEBAR_W, listY + listH, 0xFF11161E);
        g.renderOutline(listX, listY, SIDEBAR_W, listH, 0xFF39465B);
        g.drawString(this.font, "YOUR SERVANTS", listX + 6, listY + 5, 0xFF9AB0CC);

        // Right detail background
        g.fill(detailX, detailY, detailX + detailW, panelY + panelH - 6, 0xFF141A24);
        g.renderOutline(detailX, detailY, detailW, panelH - 32, 0xFF39465B);

        // Render widgets on top of panel backgrounds
        super.render(g, mouseX, mouseY, partialTick);

        renderServantList(g, mouseX, mouseY);
        renderSelectedDetails(g);
    }

    private void renderServantList(GuiGraphics g, int mouseX, int mouseY) {
        if (servants.isEmpty()) {
            g.drawWordWrap(this.font, Component.literal("No Servants yet.\n\nCraft a Servant Contract and right-click a block to summon Servant 1."),
                    listX + 6, listY + 22, SIDEBAR_W - 12, 0xFFB8C4D4);
            return;
        }

        int visible = Math.max(1, (listH - 20) / ROW_H);
        int maxScroll = Math.max(0, servants.size() - visible);
        scrollOffset = Math.min(scrollOffset, maxScroll);

        for (int i = 0; i < visible && (scrollOffset + i) < servants.size(); i++) {
            ServantSnapshot s = servants.get(scrollOffset + i);
            int ry = listY + 18 + i * ROW_H;
            int rx = listX + 3;
            int rw = SIDEBAR_W - 6;
            boolean isSelected = s.servantUuid().equals(selectedUuid);
            boolean hovered = mouseX >= rx && mouseX <= rx + rw && mouseY >= ry && mouseY <= ry + ROW_H - 2;

            int bg = isSelected ? 0xFF28435C : (hovered ? 0xFF1F2A38 : 0xFF171E29);
            int border = isSelected ? 0xFF5AE2D0 : 0xFF2A3444;
            g.fill(rx, ry, rx + rw, ry + ROW_H - 2, bg);
            g.renderOutline(rx, ry, rw, ROW_H - 2, border);

            // Status dot color
            int dotColor = switch (s.taskType()) {
                case "IDLE" -> 0xFF8894A4;
                case "GUARD", "FOLLOW", "HUNT" -> 0xFF56B4F8;
                default -> s.statusMessage().startsWith("Paused") ? 0xFFF2B63D : 0xFF4CD97B;
            };
            if (!s.loaded()) dotColor = 0xFFE06060;
            g.fill(rx + 4, ry + 6, rx + 9, ry + 11, dotColor);

            String name = this.font.plainSubstrByWidth(s.name(), rw - 16);
            g.drawString(this.font, name, rx + 12, ry + 4, 0xFFFFFFFF);

            String sub = this.font.plainSubstrByWidth(s.taskSummary(), rw - 10);
            g.drawString(this.font, sub, rx + 5, ry + 15, 0xFF9FB4CC);

            // Mini health bar
            float hpPct = s.maxHealth() > 0 ? Math.max(0f, Math.min(1f, s.health() / s.maxHealth())) : 1f;
            g.fill(rx + 3, ry + ROW_H - 5, rx + rw - 3, ry + ROW_H - 3, 0xFF2A1414);
            g.fill(rx + 3, ry + ROW_H - 5, rx + 3 + (int) ((rw - 6) * hpPct), ry + ROW_H - 3, 0xFF4CE070);
        }
    }

    private void renderSelectedDetails(GuiGraphics g) {
        ServantSnapshot sel = getSelected();
        if (sel == null) {
            g.drawCenteredString(this.font, "Select or summon a Servant", detailX + detailW / 2, detailY + 70, 0xFF9AA8BA);
            return;
        }

        // Health & coords beside rename button
        String hpText = String.format("HP %.0f/%.0f", sel.health(), sel.maxHealth());
        g.drawString(this.font, hpText, detailX + 172, detailY + 8, 0xFF7BE88E);
        String posText = "[" + sel.pos().getX() + ", " + sel.pos().getY() + ", " + sel.pos().getZ() + "]";
        g.drawString(this.font, posText, detailX + 226, detailY + 8, 0xFFB0C4DA);

        // Live status text & work progress bar
        String status = this.font.plainSubstrByWidth(sel.statusMessage(), detailW - 12);
        g.drawString(this.font, status, detailX + 5, detailY + 24, 0xFFE6EEF8);

        int barX = detailX + 4;
        int barY = detailY + 34;
        int barW = detailW - 8;
        g.fill(barX, barY, barX + barW, barY + 9, 0xFF0E131A);
        g.renderOutline(barX, barY, barW, 9, 0xFF334154);

        if (sel.progressTotal() > 0) {
            float pct = Math.min(1.0f, (float) sel.progressCurrent() / sel.progressTotal());
            int fillW = Math.max(0, (int) ((barW - 2) * pct));
            g.fill(barX + 1, barY + 1, barX + 1 + fillW, barY + 8, 0xFF3CD08C);
            String pStr = sel.progressCurrent() + " / " + sel.progressTotal() + " (" + Math.round(pct * 100) + "%)";
            g.drawCenteredString(this.font, pStr, barX + barW / 2, barY + 1, 0xFFFFFFFF);
        } else {
            String pStr = sel.taskType().equals("IDLE") ? "Idle" : "Active (" + sel.progressCurrent() + ")";
            g.drawCenteredString(this.font, pStr, barX + barW / 2, barY + 1, 0xFFBAC8D8);
        }

        // Tab-specific labels/descriptions
        int bx = detailX + 4;
        int by = detailY + 90;
        int bw = detailW - 8;

        switch (activeTab) {
            case 0 -> {
                g.drawString(this.font, "Command Anything (supports chaining with 'then'):", bx, by + 2, 0xFFD9E4F0);
                g.drawString(this.font, "Quick Orders:", bx, by + 28, 0xFF9FB4CC);
                g.drawString(this.font, "Examples: \"get 16 iron_ingot\", \"hunt zombies\", \"build zombie farm\"", bx, by + 104, 0xFF7B90A8);
            }
            case 1 -> {
                g.drawString(this.font, "Item Name or ID:", bx, by + 2, 0xFFD9E4F0);
                g.drawString(this.font, "Qty (0=Cont.)", bx + bw - 58, by + 2, 0xFFD9E4F0);
                g.drawString(this.font, "Quick Select:", bx, by + 54, 0xFF9FB4CC);
            }
            case 2 -> {
                FarmBlueprint bp = FarmBlueprints.get(selectedFarm);
                g.fill(bx, by + 40, bx + bw, by + 94, 0xFF0E131A);
                g.renderOutline(bx, by + 40, bw, 54, 0xFF2B3748);
                g.drawWordWrap(this.font, Component.literal(selectedFarm.description()), bx + 4, by + 43, bw - 8, 0xFFD7E6F5);

                StringBuilder mats = new StringBuilder("Needs: ");
                int idx = 0;
                for (Map.Entry<Item, Integer> entry : bp.materialSummary().entrySet()) {
                    if (idx >= 5) {
                        mats.append("...");
                        break;
                    }
                    if (idx > 0) mats.append(", ");
                    mats.append(entry.getValue()).append("x ").append(entry.getKey().getDescription().getString());
                    idx++;
                }
                g.drawWordWrap(this.font, Component.literal(mats.toString()), bx + 4, by + 66, bw - 8, 0xFF8CD9B2);
            }
            case 3 -> {
                g.drawString(this.font, "Guard & Defense:", bx, by - 3, 0xFFD9E4F0);
                g.drawString(this.font, "Hunt Specific Mob (zombie, cow, skeleton, hostiles):", bx, by + 54, 0xFFD9E4F0);
            }
            case 4 -> {
                g.fill(bx, by + 2, bx + bw, by + 94, 0xFF0E131A);
                g.renderOutline(bx, by + 2, bw, 92, 0xFF2B3748);

                String chestStr = sel.storagePos().map(p -> "[" + p.getX() + ", " + p.getY() + ", " + p.getZ() + "]").orElse("None (Shift+Right-Click chest or press Link Chest)");
                g.drawString(this.font, "Linked Chest: " + this.font.plainSubstrByWidth(chestStr, bw - 82), bx + 5, by + 7, 0xFFE9D27C);
                g.drawString(this.font, "Stats: Mined " + sel.blocksMined() + " | Placed " + sel.blocksPlaced()
                        + " | Collected " + sel.itemsCollected() + " | Slain " + sel.mobsDefeated(), bx + 5, by + 20, 0xFF8AE0A8);

                String queueText = sel.queuedSummary().isEmpty() ? "Queue: Empty" : "Queue: " + sel.queuedSummary();
                g.drawString(this.font, this.font.plainSubstrByWidth(queueText, bw - 10), bx + 5, by + 33, 0xFFACC0D8);

                g.drawWordWrap(this.font, Component.literal("Backpack (" + sel.usedSlots() + "/27): " + sel.inventorySummary()),
                        bx + 5, by + 48, bw - 10, 0xFFC5D4E6);
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && !servants.isEmpty()) {
            int visible = Math.max(1, (listH - 20) / ROW_H);
            if (mouseX >= listX + 3 && mouseX <= listX + SIDEBAR_W - 3 && mouseY >= listY + 18) {
                int row = (int) ((mouseY - (listY + 18)) / ROW_H);
                int idx = scrollOffset + row;
                if (row >= 0 && row < visible && idx < servants.size()) {
                    ServantSnapshot clicked = servants.get(idx);
                    selectedUuid = clicked.servantUuid();
                    draftRename = clicked.name();
                    rebuildWidgets();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= listX && mouseX <= listX + SIDEBAR_W && mouseY >= listY && mouseY <= listY + listH) {
            int visible = Math.max(1, (listH - 20) / ROW_H);
            int maxScroll = Math.max(0, servants.size() - visible);
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - (int) Math.signum(scrollY)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == InputConstants.KEY_RETURN && commandBox != null && commandBox.isFocused()) {
            ServantSnapshot sel = getSelected();
            if (sel != null) {
                executeFreeformCommand(sel);
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static int parseQty(String text, int fallback) {
        try {
            return Math.max(0, Integer.parseInt(text.trim()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
