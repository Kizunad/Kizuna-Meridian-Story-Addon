package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Roadside;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;

final class EscortCart extends RoadShow {
    static final String KIND = "escort_cart";
    static final String WARRANT = "meridian_story:convoy_warrant";
    static final long WARRANT_INTERVAL = 2 * MountainEncounters.DAY;
    static final String GUARDS = "guards";
    static final String BANDITS = "bandits";
    static final String WATCH = "watch";
    static final String CLAIM = "claim";
    static final int WAIT = 1;
    static final int RETURN = 2;
    private static final int THANKS = 65;
    private static final int SHARE = 50;
    private static final int FOUND = 40;
    private static final int WARRANTS = 2;
    private static final int BANK_RADIUS = 3;
    private static final int RETREAT = 14;
    private static final int ROUT = 2;
    private static final int START_DELAY = 80;
    private static final int FORK_REACH = 3;
    /**
     * 站位按用户在镖车模板上摆的标记（handoff/props-markers-20261130/markers.md），相对车身正中
     * {@link RoadVenue#CART_ANCHOR} 记：镖主站在车上货箱南边，四名镖师守车四角，劫匪头和六个劫匪从车尾外围上来。
     */
    static final List<Role> CAST = List.of(
            new Role("patron", new BlockPos(1, 3, 0), EntityTypes.WANDERING_TRADER, HumanoidTier.TRUE_QI),
            new Role("guard", new BlockPos(4, 0, 6), EntityTypes.VILLAGER, HumanoidTier.WANDERING_QI),
            new Role("guard_2", new BlockPos(4, 0, -4), EntityTypes.VILLAGER, HumanoidTier.WANDERING_QI),
            new Role("guard_3", new BlockPos(-4, 0, -5), EntityTypes.VILLAGER, HumanoidTier.WANDERING_QI),
            new Role("guard_4", new BlockPos(-4, 0, 6), EntityTypes.VILLAGER, HumanoidTier.WANDERING_QI),
            new Role("chief", new BlockPos(0, 0, 14), EntityTypes.VINDICATOR, HumanoidTier.WANDERING_QI),
            new Role("bandit", new BlockPos(-3, 0, 11), EntityTypes.PILLAGER, HumanoidTier.MORTAL),
            new Role("bandit_2", new BlockPos(-2, 0, 12), EntityTypes.PILLAGER, HumanoidTier.MORTAL),
            new Role("bandit_3", new BlockPos(-1, 0, 11), EntityTypes.PILLAGER, HumanoidTier.MORTAL),
            new Role("bandit_4", new BlockPos(0, 0, 12), EntityTypes.PILLAGER, HumanoidTier.MORTAL),
            new Role("bandit_5", new BlockPos(1, 0, 11), EntityTypes.PILLAGER, HumanoidTier.MORTAL),
            new Role("bandit_6", new BlockPos(2, 0, 12), EntityTypes.PILLAGER, HumanoidTier.MORTAL));
    private static final List<String> DEFENDERS = CAST.stream().map(Role::name)
            .filter(name -> name.equals("patron") || title(name).equals("guard")).toList();
    private static final List<String> RAIDERS = CAST.stream().map(Role::name)
            .filter(name -> name.equals("chief") || title(name).equals("bandit")).toList();
    private static final List<String> GUARD_ROLES = CAST.stream().map(Role::name)
            .filter(name -> title(name).equals("guard")).toList();
    /** orch 12-04 暂定：护车胜后镖师还站着这么多人，镖师才另给一卷。 */
    static final int GUARDS_STANDING = 3;

    @Override
    java.util.Optional<String> skin(String role) {
        // 镖头、山贼头目各一张；同一场的四个镖师、六个喽啰每人一张（同一份服装底稿，脸、头巾帽、衣色各不相同），
        // guard_2 就是 escort_guard_2，bandit_3 就是 bandit_3。
        return java.util.Optional.ofNullable(switch (title(role)) {
            case "patron" -> "escort_chief";
            case "guard" -> role.equals("guard") ? "escort_guard" : "escort_" + role;
            case "chief" -> "bandit_chief";
            case "bandit" -> role;
            default -> null;
        });
    }

    EscortCart(MountainEncounters events) {
        super(events, KIND);
    }

    @Override
    List<Role> cast() {
        return CAST;
    }

    @Override
    BlockPos spot(ServerLevel level, BlockPos center, Role role) {
        return RoadVenue.get(level).at(center, KIND, role.offset());
    }

    /** 镖主、镖师朝车尾（模板南面）望着劫匪来的方向；劫匪朝车头（北面）对着车。 */
    @Override
    void stand(ServerLevel level, BlockPos center, Role role, Mob actor) {
        var local = RAIDERS.contains(role.name()) ? Direction.NORTH : Direction.SOUTH;
        float yaw = RoadVenue.get(level).facing(center, KIND, local).toYRot();
        actor.setYRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setYBodyRot(yaw);
    }

    static BlockPos at(ServerLevel level, BlockPos center, BlockPos local) {
        return RoadVenue.get(level).at(center, KIND, local);
    }

    boolean escort(ServerPlayer player, Roadside drawn, BlockPos center) {
        var favor = drawn.getMountainHistoryMap().values().stream().filter(c -> c.getEscortFavor()
                && c.getBanner().equals(KIND) && c.getSite() != center.asLong()).findFirst();
        if (favor.isEmpty()) {
            return false;
        }
        UUID visit = UUID.randomUUID();
        var c = MountainEncounters.scene(player, drawn, KIND, center)
                .setStage("escort")
                .setBanner(KIND)
                .putCast("guard", visit.toString())
                .build();
        var level = player.level();
        var venue = RoadVenue.get(level);
        if (!venue.place(level, center, KIND, c.getActor(), player.blockPosition())) {
            return false;
        }
        var guest = HumanoidVisitors.enter(player, visit, Component.translatable(key("guard")),
                at(level, center, RoadVenue.BANK));
        if (guest.isEmpty() || !events.open(player, drawn, c, favor)) {
            HumanoidVisitors.depart(level, visit);
            venue.release(level, center, KIND, c.getActor());
            return false;
        }
        MountainEncounters.mark(player, guest.get());
        StoryReactions.assign(guest.get(), StoryReactions.FIGHTER, KIND + ":" + c.getNumber());
        StorySkins.dress(guest.get(), "escort_guard");
        MountainEncounters.narrate(player, c, "favor");
        return true;
    }

    private void accompany(ServerPlayer player, RoadsideCase c) {
        var guard = actor(player, c, "guard");
        if (guard.isEmpty()) {
            leave(player, c);
            return;
        }
        var mob = guard.get();
        mob.setNoAi(false /* noAi */);
        mob.getNavigation().moveTo(player, 1);
        var fork = at(player.level(), site(c), RoadVenue.FORK);
        if (player.blockPosition().distSqr(fork) <= FORK_REACH * FORK_REACH && MountainEncounters.near(player, mob)) {
            end(player, c, "fork");
        }
    }

    static ItemStack crate(RoadsideCase c) {
        var stack = new ItemStack(Items.CHEST);
        var tag = new CompoundTag();
        tag.putString("meridian_story:crate", c.getActor());
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.translatable(MountainEncounters.PREFIX + KIND + ".crate"));
        return StoryIcons.apply(stack);
    }

    @Override
    void opened(ServerPlayer player, RoadsideCase c) {
        if (player.level().getBlockEntity(at(player.level(), site(c), RoadVenue.CRATE)) instanceof Container box) {
            box.setItem(0, crate(c));
            box.setChanged();
        }
        armChief(player, c);
    }

    /** 山贼头目入场就会一卷、身上带着这一卷：打你时用得上，死了（谁打死的都算）随身掉。每场只开一次。 */
    private static void armChief(ServerPlayer player, RoadsideCase c) {
        var chief = actor(player, c, "chief");
        var scroll = StoryScrolls.pick(StoryScrolls.pool(StoryScrolls.ESCORT_CHIEF),
                StoryScrolls.seed(c.getActor(), StoryScrolls.ESCORT_CHIEF));
        if (chief.isPresent() && scroll.isPresent()) {
            StoryScrolls.teach(chief.get(), scroll.get());
            StoryScrolls.arm(chief.get(), new ItemStack(scroll.get()));
        }
        if (chief.isPresent()) {
            StoryScrolls.extra(StoryScrolls.ESCORT_CHIEF, c.getActor()).ifPresent(more -> {
                StoryScrolls.teach(chief.get(), more);
                StoryScrolls.arm(chief.get(), new ItemStack(more));
            });
        }
    }

    @Override
    void offer(ServerPlayer player, RoadsideCase c) {
        if (c.getStage().equals(CLAIM)) {
            button(player, c, RETURN, "return", Component.translatable(key("return.cost"), crate(c).getHoverName()));
        } else if (c.getStage().equals(OPEN)) {
            MountainEncounters.narrate(player, c, "opening");
            button(player, c, WAIT, WATCH, Component.translatable(key("watch.cost")));
        }
    }

    @Override
    boolean choose(ServerPlayer player, RoadsideCase c, int option) {
        if (option == WAIT && c.getStage().equals(OPEN) && onBank(player, c)) {
            return events.update(player, c, c.toBuilder().setStage(WATCH).build());
        }
        if (option == RETURN && c.getStage().equals(CLAIM) && nearby(player, c, "owner") && matchingBill(player, c)) {
            return deliver(player, c, "owner", "returned");
        }
        return false;
    }

    private static boolean onBank(ServerPlayer player, RoadsideCase c) {
        var bank = at(player.level(), site(c), RoadVenue.BANK);
        return player.blockPosition().distSqr(bank) <= BANK_RADIUS * BANK_RADIUS;
    }

    private static boolean matchingBill(ServerPlayer player, RoadsideCase c) {
        var mark = crate(c).get(DataComponents.CUSTOM_DATA);
        return actor(player, c, "owner").map(Mob::getOffhandItem)
                .filter(bill -> bill.is(Items.PAPER) && mark.equals(bill.get(DataComponents.CUSTOM_DATA))).isPresent();
    }

    @Override
    String reaction(String role) {
        // 镖主不会武，先求饶再跑；护卫、匪都是会武的。
        return role.equals("patron") ? StoryReactions.PLEADER : StoryReactions.FIGHTER;
    }

    /** 车上、车下两拨人谁打谁由本场每刻派（{@link #engage}），挨打的各算各的：不然打了镖师，劫匪也跟着来打你。 */
    @Override
    String side(String scene, String role) {
        return scene + ":" + role;
    }

    /** 玩家亲手打过、这会儿正冲着玩家来（还手、求饶、逃）的人带这个标签。 */
    private static final String PROVOKED = "meridian_story.cart_provoked";

    /** 挨了玩家打、反应还没完的人先跟玩家了结，不派他去打对面；反应完了摘掉标签，照旧听派。 */
    private static boolean provoked(Mob mob) {
        if (!mob.entityTags().contains(PROVOKED)) {
            return false;
        }
        if (HumanoidReactions.busy(mob)) {
            return true;
        }
        mob.removeTag(PROVOKED);
        return false;
    }

    @Override
    void strike(ServerPlayer player, RoadsideCase c, Mob mob) {
        mob.addTag(PROVOKED);
        if (!c.getStage().equals(OPEN)) {
            return;
        }
        String id = mob.getStringUUID();
        String side;
        if (DEFENDERS.stream().anyMatch(role -> id.equals(c.getCastOrDefault(role, "")))) {
            side = BANDITS;
        } else if (RAIDERS.stream().anyMatch(role -> id.equals(c.getCastOrDefault(role, "")))) {
            side = GUARDS;
        } else {
            return;
        }
        var chosen = c.toBuilder()
                .setFirstTarget(id)
                .setStage(side)
                .build();
        events.update(player, c, chosen);
    }

    @Override
    void tick(ServerPlayer player, RoadsideCase c) {
        if (c.getStage().equals("escort")) {
            accompany(player, c);
            return;
        }
        if (c.getStage().equals(CLAIM)) {
            if (actor(player, c, "owner").isEmpty() || !hasCargo(player, c)) {
                end(player, c, "withdraw");
            }
            return;
        }
        if (c.getStage().equals("pursued")) {
            var pursuers = standing(player, c, team(c.getWinner()));
            pursuers.forEach(mob -> HumanoidVisitors.engage(mob, player));
            if (pursuers.isEmpty()) {
                end(player, c, "withdraw");
            }
            return;
        }
        if (c.getStage().equals(WATCH) && !onBank(player, c)) {
            leave(player, c);
            return;
        }
        if (c.getStage().equals(OPEN) && gathering(player, c)) {
            // 人没到齐不开打；开打前那几秒从到齐算起，路上隔一阵把起点往后推。
            long now = player.level().getGameTime();
            if (now - c.getArrivedAt() >= START_DELAY / 2) {
                events.update(player, c, c.toBuilder().setArrivedAt(now).build());
            }
            return;
        }
        var guards = standing(player, c, DEFENDERS);
        var bandits = standing(player, c, RAIDERS);
        if (!guards.isEmpty() && !bandits.isEmpty()) {
            if (!c.getStage().equals(OPEN) || player.level().getGameTime() - c.getArrivedAt() >= START_DELAY) {
                engage(guards, bandits, c.getStage().equals(BANDITS) ? player : null);
                engage(bandits, guards, c.getStage().equals(GUARDS) ? player : null);
            }
            return;
        }
        if (guards.isEmpty() && bandits.isEmpty()) {
            leave(player, c);
            return;
        }
        String winner = guards.isEmpty() ? BANDITS : GUARDS;
        settle(player, c, winner);
    }

    /** 玩家提前动了手时可能还有人在路上：他们走到了再加入，也不派人追出去打路上的。 */
    private static void engage(List<Mob> team, List<Mob> rivals, ServerPlayer enemyPlayer) {
        for (var mob : team) {
            if (HumanoidApproaches.onTheWay(mob) || provoked(mob)) {
                continue;
            }
            var nearest = rivals.stream().filter(rival -> !HumanoidApproaches.onTheWay(rival))
                    .min(Comparator.comparingDouble(rival -> mob.distanceTo(rival)));
            if (enemyPlayer != null && (nearest.isEmpty()
                    || mob.distanceTo(enemyPlayer) < mob.distanceTo(nearest.get()))) {
                HumanoidVisitors.engage(mob, enemyPlayer);
            } else {
                nearest.ifPresent(rival -> HumanoidVisitors.engage(mob, rival));
            }
        }
    }

    private static List<String> team(String side) {
        return side.equals(GUARDS) ? DEFENDERS : RAIDERS;
    }

    private static List<Mob> standing(ServerPlayer player, RoadsideCase c, List<String> roles) {
        return roles.stream().flatMap(role -> actor(player, c, role).stream())
                .filter(mob -> mob.getHealth() > ROUT && (HumanoidApproaches.onTheWay(mob)
                        || mob.blockPosition().distSqr(site(c)) < RETREAT * RETREAT))
                .toList();
    }

    private void settle(ServerPlayer player, RoadsideCase c, String winner) {
        var won = c.toBuilder().setWinner(winner).build();
        if (c.getStage().equals(WATCH)) {
            if (c.getRoll() < FOUND) {
                deliver(player, won, player.getStringUUID(), "salvage");
            } else {
                var chased = won.toBuilder().setStage("pursued").build();
                if (events.update(player, c, chased)) {
                    MountainEncounters.narrate(player, chased, "spotted");
                }
            }
        } else if (!winner.equals(c.getStage())) {
            leave(player, won);
        } else if (winner.equals(GUARDS)) {
            defend(player, c, won);
        } else if (c.getRoll() < SHARE) {
            deliver(player, won, player.getStringUUID(), "share");
        } else {
            var notice = won.toBuilder()
                    .setWarrants(WARRANTS)
                    .setReturnParty(WARRANT)
                    .build();
            var pos = at(player.level(), site(c), RoadVenue.FORK);
            if (player.level().getBlockState(pos).canBeReplaced() && player.level().setBlockAndUpdate(pos,
                    Blocks.OAK_SIGN.defaultBlockState())
                    && player.level().getBlockEntity(pos) instanceof SignBlockEntity sign) {
                sign.updateText(text -> text.setMessage(0, Component.translatable(key("notice"))), true /* front */);
                end(player, notice, "wanted");
            }
        }
    }

    private void defend(ServerPlayer player, RoadsideCase before, RoadsideCase won) {
        if (won.getRoll() < THANKS) {
            boolean present = actor(player, won, "patron").isPresent();
            if (present && award(player, won)) {
                var paid = won.toBuilder()
                        .setEscortFavor(true /* escortFavor */)
                        .setPayment("award")
                        .build();
                // 守住的镖师名单要在收场以前点：收场以后他们就撤了。
                var guards = standing(player, won, GUARD_ROLES);
                if (end(player, paid, "paid")) {
                    thank(player, paid, guards);
                }
            } else if (present) {
                // 行囊没有收款空间时，赏银仍在本案钱匣。
                return;
            } else {
                leave(player, won);
            }
            return;
        }
        UUID visit = UUID.randomUUID();
        var owner = HumanoidVisitors.enter(player, visit, Component.translatable(key("owner")),
                at(player.level(), site(won), RoadVenue.FORK));
        if (owner.isPresent()) {
            StoryReactions.assign(owner.get(), StoryReactions.PLEADER, KIND + ":" + won.getNumber());
            MountainEncounters.mark(player, owner.get());
            StorySkins.dress(owner.get(), "cart_owner");
            var bill = new ItemStack(Items.PAPER);
            bill.set(DataComponents.CUSTOM_DATA, crate(won).get(DataComponents.CUSTOM_DATA));
            bill.set(DataComponents.CUSTOM_NAME, Component.translatable(key("bill")));
            owner.get().setItemSlot(EquipmentSlot.OFFHAND, StoryIcons.apply(bill));
            var claim = won.toBuilder()
                    .putCast("owner", visit.toString())
                    .setStage(CLAIM)
                    .build();
            if (events.update(player, before, claim)) {
                for (String id : before.getCastMap().values()) {
                    MountainEncounters.actor(player, id).ifPresent(HumanoidVisitors::restrain);
                }
                MountainEncounters.narrate(player, claim, "claimed");
                // 货主从看不见处走来：走到了再报选项（路上右键只提示还在走，StoryEntrances）。
                StoryEntrances.whenReady(owner.get(), mob -> events.current(player)
                        .filter(open -> open.getStage().equals(CLAIM)
                                && open.getCastMap().getOrDefault("owner", "").equals(visit.toString()))
                        .ifPresent(open -> offer(player, open)));
            } else {
                HumanoidVisitors.depart(player.level(), visit);
            }
        }
    }

    /**
     * 收场已经落档以后再给卷，读档重进不会再走到这里。镖头随赏银递一卷；镖师还站着 {@link #GUARDS_STANDING} 人以上
     * （玩家护住了人），离你最近的那个镖师另给一卷。池还空着就不给。
     */
    private static void thank(ServerPlayer player, RoadsideCase c, List<Mob> guards) {
        var patron = actor(player, c, "patron");
        var gift = StoryScrolls.pick(StoryScrolls.pool(StoryScrolls.ESCORT_PATRON),
                StoryScrolls.seed(c.getActor(), StoryScrolls.ESCORT_PATRON));
        if (patron.isPresent() && gift.isPresent()) {
            StoryScrolls.hand(patron.get(), player, new ItemStack(gift.get()), "escort_patron_scroll");
            MountainEncounters.narrate(player, c, "scroll.patron");
            StoryScrolls.extra(StoryScrolls.ESCORT_PATRON, c.getActor()).ifPresent(more -> {
                StoryScrolls.give(player, new ItemStack(more));
                MountainEncounters.narrate(player, c, "scroll.patron.extra");
            });
        }
        if (guards.size() < GUARDS_STANDING) {
            return;
        }
        var nearest = guards.stream().min(Comparator.comparingDouble(mob -> mob.distanceToSqr(player))).orElseThrow();
        var share = StoryScrolls.pick(StoryScrolls.pool(StoryScrolls.ESCORT_GUARD),
                StoryScrolls.seed(c.getActor(), StoryScrolls.ESCORT_GUARD));
        if (share.isPresent()) {
            StoryScrolls.hand(nearest, player, new ItemStack(share.get()), "escort_guard_scroll");
            MountainEncounters.narrate(player, c, "scroll.guard");
            StoryScrolls.extra(StoryScrolls.ESCORT_GUARD, c.getActor()).ifPresent(more -> {
                StoryScrolls.give(player, new ItemStack(more));
                MountainEncounters.narrate(player, c, "scroll.guard.extra");
            });
        }
    }

    private boolean hasCargo(ServerPlayer player, RoadsideCase c) {
        return player.level().getBlockEntity(at(player.level(), site(c), RoadVenue.CRATE)) instanceof Container box
                && ItemStack.isSameItemSameComponents(crate(c), box.getItem(0));
    }

    private boolean deliver(ServerPlayer player, RoadsideCase c, String holder, String ending) {
        var spot = at(player.level(), site(c), RoadVenue.CRATE);
        if (!c.getCrateHolder().isEmpty() || !(player.level().getBlockEntity(spot) instanceof Container box)
                || !ItemStack.isSameItemSameComponents(crate(c), box.getItem(0))) {
            end(player, c, "withdraw");
            return false;
        }
        var transferred = c.toBuilder().setCrateHolder(holder).build();
        var current = events.current(player);
        if (current.isEmpty() || !current.get().getActor().equals(c.getActor())
                || !current.get().getCrateHolder().isEmpty() || !events.update(player, current.get(), transferred)) {
            return false;
        }
        var goods = box.removeItem(0, 1);
        box.setChanged();
        if (holder.equals("owner")) {
            var owner = actor(player, c, holder).orElseThrow();
            MobInventories.open(owner).insert(goods);
            if (!goods.isEmpty()) {
                owner.spawnAtLocation(player.level(), goods);
            }
        } else if (!player.getInventory().add(goods)) {
            player.drop(goods, false /* random velocity */);
        }
        end(player, transferred, ending);
        return true;
    }

    @Override
    void leave(ServerPlayer player, RoadsideCase c) {
        if (!c.getStage().equals(CLAIM)) {
            end(player, c, "withdraw");
        }
    }
}
