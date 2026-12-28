package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.Price;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.CrisisRaiders;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.CrisisArrival;
import dev.kizuna.meridian.humanoid.server.CrisisRules;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Claim;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.FateJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.LineState;
import dev.kizuna.meridian.story.server.StoryLine;
import dev.kizuna.meridian.story.server.StoryProgress;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

final class FateScenes {
    static final Identifier ACTION = Identifier.parse("meridian_story:fate");
    static final String PREFIX = "story.meridian_story.fate.";
    static final String COMPANION = "meridian_story.fate_visitor.";
    private static final int PRICE = 8;
    /** 卦金：铜钱 PRICE 文，走 CurrencyService 报价结算。 */
    private static final Price FEE = new Price(Identifier.parse("meridian_currency:copper"), PRICE);
    private static final Identifier READING_FEE = Identifier.parse("meridian_story:reading_fee");
    /** 算命人碗里攒下的卦钱：够给一块碎银找零（一百文减八文卦金）。 */
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper_cash");
    private static final int BOWL = 96;
    private static final Identifier ESCORT_BANNER = Identifier.withDefaultNamespace("red_banner");
    private static final int RANGE = 6;
    // 批命、镖师两章里死了的人：本人走出这么远或换了章，才另请一位。
    private static final int FALLEN_RADIUS = 32;
    private record Fallen(String chapter, BlockPos at) { }
    private final Map<UUID, Fallen> fallen = new HashMap<>();
    private static final int APPROACH = 14;
    private static final long GRIEF = 7 * CrisisRules.DAY_TICKS;
    private static final double WALK_SPEED = 0.75;
    private static final int MIN_PACES = 1;
    private final StoryStore store;
    private final FateSeer seer = new FateSeer();
    private final FateQuest quest;
    private final PendingChoices<Offer> offers = new PendingChoices<Offer>().followSpeakers();
    /** 列过选项又从东西掉落处走开的人：再走近时重列一遍，那里没有人可以搭话。 */
    private final Set<UUID> strayed = new HashSet<>();
    private final Map<UUID, UUID> opened = new HashMap<>();
    /** 一排选项列出来这么久（刻）以后，再搭话就重列一排：选项不过期，可那一排多半已经被聊天顶走了。 */
    static final int RELIST = 600;
    /** 最近一次给他列选项的时刻。 */
    private final Map<UUID, Long> listed = new HashMap<>();
    private StoryLine definition;

    record Offer(long revision, String actor, List<String> choices) { }

    FateScenes(StoryStore store) {
        this.store = store;
        this.quest = new FateQuest(store);
    }

    void definitions(StoryLine line) {
        definition = line;
        // 重载使旧按钮失效，已见过的演员在本次在线期间仍只开场一次。
        offers.reset();
    }

    void leave(ServerPlayer player) {
        offers.leave(player);
        strayed.remove(player.getUUID());
        opened.remove(player.getUUID());
        listed.remove(player.getUUID());
        fallen.remove(player.getUUID());
    }

    void register() {
        seer.register();
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof Villager escort
                    && escort.entityTags().stream().anyMatch(tag -> tag.startsWith(COMPANION))) {
                StoryLoot.strip(escort);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof Villager escort && escort.level() instanceof ServerLevel level) {
                escort.entityTags().stream().filter(tag -> tag.startsWith(COMPANION)).findFirst()
                        .ifPresent(tag -> FateDeaths.get(level)
                                .died(tag.substring(COMPANION.length()), escort.getUUID()));
            }
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (taken <= 0 || !(entity.level() instanceof ServerLevel level)) {
                return;
            }
            for (var owner : level.players()) {
                var view = store.read(owner);
                if (view.isPresent() && eligible(view.get()) && chapter(view.get()).equals("walking")
                        && view.get().crisis().getPending().getParty().equals(FateRoad.AMBUSH)) {
                    var fate = view.get().progress().getFate();
                    if (!fate.getBlood() && (entity == owner || entity.getStringUUID().equals(fate.getActor())
                            || view.get().crisis().getPending().getRaidersList().contains(entity.getStringUUID()))) {
                        update(owner, view.get(), data -> data.setBlood(true /* blood */));
                    }
                }
            }
        });
        UseEntityCallback.EVENT.register((actor, world, hand, target, hit) -> {
            if (actor instanceof ServerPlayer owner && hand == InteractionHand.MAIN_HAND
                    && interact(owner, target)) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((actor, world, hand, target, hit) -> {
            if (actor instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND
                    && target instanceof Mob mob) {
                store.read(player).filter(this::eligible).filter(view -> personal(player, view, mob))
                        .ifPresent(view -> attack(player, view, mob));
            }
            return InteractionResult.PASS;
        });
        UseItemCallback.EVENT.register((reader, level, hand) -> {
            if (reader instanceof ServerPlayer player && use(player, player.getItemInHand(hand))) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
    }

    private boolean eligible(StoryStore.View view) {
        return definition != null && definition.eligible(view.facts().origin())
                && view.progress().containsLines(FateRoad.LINE)
                && FateRoad.state(view.progress()).getEnding().isEmpty();
    }

    private static String chapter(StoryStore.View view) {
        return FateRoad.state(view.progress()).getChapter();
    }

    private static boolean personal(ServerPlayer player, StoryStore.View view, Mob actor) {
        return actor.isAlive() && player.isAlive() && !player.isSpectator() && player.level() == actor.level()
                && player.level().dimension() == Level.OVERWORLD && player.distanceTo(actor) <= RANGE
                && actor.getStringUUID().equals(view.progress().getFate().getActor());
    }

    static Mob actor(ServerPlayer owner, FateJourney fate) {
        String id = fate.getActor();
        if (!id.isEmpty() && owner.level().getEntity(UUID.fromString(id)) instanceof Mob mob) {
            return mob;
        }
        return null;
    }

    private void attack(ServerPlayer player, StoryStore.View view, Mob mob) {
        if (chapter(view).equals("reading")) {
            if (advance(player, view, "strike", data -> data.clearActor())) {
                narrate(player, "strike.after");
                FateSeer.rise(mob);
                mob.removeTag(COMPANION + player.getStringUUID());
                mob.setNoAi(false /* noAi */);
            }
        } else if (chapter(view).equals("temple") && !CrisisSlot.occupied(view.crisis())) {
            CrisisEncounters.challenge(player, FateRoad.MASTER, mob);
        }
    }

    void tick(ServerPlayer owner, StoryStore.View view) {
        if (!eligible(view) || owner.level().dimension() != Level.OVERWORLD
                || !owner.isAlive() || owner.isSpectator()) {
            return;
        }
        var fate = view.progress().getFate();
        switch (chapter(view)) {
            case "reading", "escort" -> opening(owner, view);
            case "walking" -> accompany(owner, view);
            case "paid_hand" -> {
                var pending = view.crisis().getPending();
                if (pending.getParty().equals(FateRoad.HIRED) && pending.getArrived()
                        && !fate.getHired().equals(pending.getLeader())) {
                    update(owner, view, data -> data
                            .setHired(pending.getLeader())
                            .setRequest(pending.getRoadRequest()));
                }
            }
            case "search" -> approachEvidence(owner, view, "slip");
            case "temple" -> temple(owner, view);
            case "victory" -> approachEvidence(owner, view, "notebook");
            case "directions", "unread", "decision" -> recover(owner, view);
            default -> { }
        }
    }

    private void opening(ServerPlayer owner, StoryStore.View view) {
        var fate = view.progress().getFate();
        var deaths = FateDeaths.get(owner.level());
        String dead = deaths.receipt(owner.getStringUUID());
        if (!dead.isEmpty() && dead.equals(fate.getActor())
                && update(owner, view, FateJourney.Builder::clearActor)) {
            deaths.acknowledge(owner.getStringUUID(), dead);
            fallen.put(owner.getUUID(), new Fallen(chapter(view), owner.blockPosition()));
            return;
        }
        if (fate.getActor().isEmpty() && !CrisisSlot.occupied(view.crisis())) {
            var mark = fallen.get(owner.getUUID());
            if (mark != null && mark.chapter().equals(chapter(view))
                    && owner.blockPosition().closerThan(mark.at(), FALLEN_RADIUS)) {
                return;
            }
            fallen.remove(owner.getUUID());
            meet(owner, view);
            return;
        }
        var guest = actor(owner, fate);
        boolean reading = chapter(view).equals("reading");
        // 算命人走来、生火、坐定以前不开场。
        if (guest != null && reading && !seer.settle(owner, guest)) {
            return;
        }
        if (guest != null && !opened(owner, guest) && personal(owner, view, guest) && owner.hasLineOfSight(guest)) {
            opened.put(owner.getUUID(), guest.getUUID());
            String prompt = reading ? "reading" : "escort.scene";
            narrate(owner, prompt);
            if (reading) {
                // 算命人听见脚步，手停在卦钱上，侧耳朝你。
                FateSeer.listen(guest);
            }
            present(owner, view, guest.getStringUUID());
        }
    }

    private boolean opened(ServerPlayer owner, Mob guest) {
        return guest.getUUID().equals(opened.get(owner.getUUID()));
    }

    private void meet(ServerPlayer player, StoryStore.View view) {
        var gate = FateSites.gate(player);
        if (gate.isEmpty()) {
            return;
        }
        var level = player.level();
        boolean reading = chapter(view).equals("reading");
        Optional<? extends Mob> guest;
        if (reading) {
            // 白天走到村边就来：他自己带火，从你看不见的地方走来（FateSeer），不再要你生篝火。
            if (CrisisArrival.nightfall(level.getOverworldClockTime())) {
                return;
            }
            guest = seer.arrive(player, Component.translatable(PREFIX + "seer"));
        } else {
            // 少年镖师从玩家看不见的地方走过来（不在眼前冒出来，用户 12-15）。
            guest = HumanoidVisitors.approach(player, UUID.randomUUID(), Component.translatable(PREFIX + "escort"),
                    new HumanoidVisitors.Guest<>(net.minecraft.world.entity.EntityTypes.VILLAGER, null));
        }
        if (guest.isEmpty()) {
            return;
        }
        Mob actor = guest.get();
        actor.addTag(COMPANION + player.getStringUUID());
        StorySkins.dress(actor, reading ? "blind_seer" : "young_escort");
        if (reading) {
            // 碗里有攒下的卦钱，客人拿碎银付卦金时找得开（走查 D16）。
            var cash = BuiltInRegistries.ITEM.getValue(COPPER);
            var bowl = dev.kizuna.meridian.inventory.MobInventories.open(actor);
            for (int left = BOWL; left > 0; left -= cash.getDefaultMaxStackSize()) {
                bowl.insert(new ItemStack(cash, Math.min(left, cash.getDefaultMaxStackSize())));
            }
        }
        if (!reading) {
            actor.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(BuiltInRegistries.ITEM.getValue(ESCORT_BANNER)));
        }
        // 镖师会武，挨打还手；算命人眼盲、不会武，先求饶，再打就摸索着逃（清点表 25 行推荐）。
        StoryReactions.assign(actor, reading ? StoryReactions.PLEADER : StoryReactions.FIGHTER, FateRoad.LINE);
        if (!update(player, view, data -> data
                .setActor(actor.getStringUUID())
                .setGate(gate.get().asLong()))) {
            HumanoidVisitors.depart(level, actor.getUUID());
        }
    }

    private void accompany(ServerPlayer owner, StoryStore.View view) {
        var fate = view.progress().getFate();
        var deaths = FateDeaths.get(owner.level());
        String dead = deaths.receipt(owner.getStringUUID());
        if (!dead.isEmpty() && dead.equals(fate.getActor())) {
            if (advance(owner, view, "death", data -> data
                    .setDeceased(dead)
                    .clearActor()
                    .setGrievingUntil(view.facts().ticks() + GRIEF))) {
                deaths.acknowledge(owner.getStringUUID(), dead);
                narrate(owner, "death.after");
            }
            return;
        }
        var escort = actor(owner, fate);
        // 缺席也可能只是区块卸载。直到同 UUID 的角色回来才继续护送。
        if (escort == null || !escort.isAlive()) {
            return;
        }
        var gate = BlockPos.of(fate.getGate());
        if (owner.blockPosition().closerThan(gate, RANGE) && escort.blockPosition().closerThan(gate, RANGE)
                && !CrisisSlot.occupied(view.crisis())) {
            if (advance(owner, view, "gate", FateJourney.Builder::clearActor)) {
                HumanoidVisitors.depart(owner.level(), escort.getUUID());
                String line = "quiet";
                if (fate.getBlood()) {
                    line = "blood";
                } else if (fate.getAmbushed()) {
                    line = "safe";
                }
                narrate(owner, "gate." + line);
            }
            return;
        }
        if (escort.distanceTo(owner) <= APPROACH) {
            escort.getNavigation().moveTo(owner, WALK_SPEED);
        }
        var pending = view.crisis().getPending();
        if (pending.getParty().equals(FateRoad.AMBUSH) && pending.getArrived()
                && owner.level().getEntity(UUID.fromString(pending.getLeader())) instanceof Mob enemy
                && CrisisRaiders.threatenEscort(owner, pending.getRoadRequest(), enemy, escort)
                && !fate.getAmbushed()) {
            if (update(owner, view, data -> data.setAmbushed(true /* ambushed */))) {
                narrate(owner, "ambush");
            }
        }
    }

    private void approachEvidence(ServerPlayer owner, StoryStore.View view, String reward) {
        var claim = FateRoad.state(view.progress()).getClaimsMap().get(reward);
        if (claim != null && due(owner, claim, sent(owner, view, "", choices(chapter(view))))) {
            present(owner, view, "");
        }
    }

    /** 走到掉落处该不该列选项：没列过就列；列过的，走开又回来才重列。 */
    private boolean due(ServerPlayer owner, Claim claim, boolean sent) {
        if (!nearFall(owner, claim)) {
            boolean away = !owner.blockPosition().closerThan(
                    BlockPos.containing(claim.getX(), claim.getY(), claim.getZ()), APPROACH);
            if (away) {
                strayed.add(owner.getUUID());
            }
            return false;
        }
        boolean back = strayed.remove(owner.getUUID());
        return !sent || back;
    }

    private static boolean nearFall(ServerPlayer player, Claim claim) {
        return player.level().dimension().identifier().toString().equals(claim.getDimension())
                && player.distanceToSqr(claim.getX(), claim.getY(), claim.getZ()) < RANGE * RANGE;
    }

    private void temple(ServerPlayer player, StoryStore.View view) {
        var fate = view.progress().getFate();
        if (!fate.hasTemple() || CrisisSlot.occupied(view.crisis())) {
            return;
        }
        var site = BlockPos.of(fate.getTemple());
        if (!player.blockPosition().closerThan(site, APPROACH)) {
            return;
        }
        var state = FateRoad.state(view.progress());
        if (fate.getRequest() == state.getRevision() && !fate.getActor().isEmpty()) {
            return;
        }
        var spot = FateSites.feet(player.level(), site);
        // 庙里的剑客本来就在：庙前此刻有人看得见就先不现身，等玩家转开（不当面冒出来，用户 12-15）；
        // 一直被盯着就一直不现身（orch 12-16 20:14）。
        if (spot.isEmpty() || !HumanoidVisitors.clearToAppear(player.level(), spot.get(),
                "fate:" + player.getUUID() + ":" + state.getRevision())) {
            return;
        }
        var guest = HumanoidVisitors.swordsman(player.level(), spot.get(), Component.translatable(PREFIX + "master"));
        StorySkins.dress(guest, "temple_cultist");
        if (!update(player, view, data -> data
                .setActor(guest.getStringUUID())
                .setRequest(state.getRevision()))) {
            guest.discard();
            return;
        }
        narrate(player, "arrival");
        if (state.containsOutcomes("temple")) {
            narrate(player, "return");
        }
        store.read(player).ifPresent(current -> present(player, current, guest.getStringUUID()));
    }

    private boolean interact(ServerPlayer owner, Entity entity) {
        var sample = store.read(owner);
        if (sample.isEmpty() || !eligible(sample.get()) || !(entity instanceof Mob mob)
                || !personal(owner, sample.get(), mob)) {
            return false;
        }
        var view = sample.get();
        String chapter = chapter(view);
        if (sent(owner, view, speaker(chapter, mob.getStringUUID()), choices(chapter)) && justListed(owner)) {
            // 上一排选项刚列不久、还能点：不再发一排一样的，打开聊天框让他点。
            if (ServerPlayNetworking.canSend(owner, JianghuBearings.OPEN_CHOICES)) {
                ServerPlayNetworking.send(owner, new JianghuBearings.OpenChoices());
            }
        } else if ((!chapter.equals("reading") && !chapter.equals("escort")) || opened(owner, mob)) {
            present(owner, view, mob.getStringUUID());
        }
        return true;
    }

    private void recover(ServerPlayer player, StoryStore.View view) {
        String reward = "notebook";
        if (chapter(view).equals("directions")) {
            reward = "slip";
        }
        var letter = letter(player, view, reward);
        var again = List.of("recover");
        if (letter.isPresent() && letter.get().carried(player) == 0
                && due(player, letter.get().claim(), sent(player, view, "", again))) {
            offer(player, view, "", "recover", again);
        }
    }

    private static Optional<StoryLetters> letter(ServerPlayer player, StoryStore.View view, String id) {
        return Optional.ofNullable(FateRoad.state(view.progress()).getClaimsMap().get(id))
                .map(claim -> new StoryLetters(player.getStringUUID(), FateRoad.LINE, id, claim));
    }

    private boolean use(ServerPlayer player, ItemStack stack) {
        var current = store.read(player);
        if (current.isEmpty() || !eligible(current.get())) {
            return false;
        }
        var view = current.get();
        if (letter(player, view, "notebook").filter(book -> book.matches(stack)).isPresent()) {
            if (chapter(view).equals("unread") && !advance(player, view, "read", data -> {})) {
                return false;
            }
            store.read(player).filter(v -> chapter(v).equals("decision")).ifPresent(v -> present(player, v, ""));
            return true;
        }
        if (letter(player, view, "slip").filter(slip -> slip.matches(stack)).isPresent()) {
            directions(player, view);
            if (chapter(view).equals("directions")) {
                present(player, view, "");
            }
            return true;
        }
        return false;
    }

    private static void directions(ServerPlayer owner, StoryStore.View view) {
        var pos = BlockPos.of(view.progress().getFate().getTemple());
        var origin = owner.blockPosition();
        int deltaX = pos.getX() - origin.getX();
        int deltaZ = pos.getZ() - origin.getZ();
        double distance = Math.sqrt((double) deltaX * deltaX + (double) deltaZ * deltaZ);
        int paces = Math.max(MIN_PACES, (int) Math.round(distance));
        String direction = direction(deltaX, deltaZ);
        owner.sendSystemMessage(Component.translatable(PREFIX + "direction",
                Component.translatable(PREFIX + "direction." + direction), paces));
    }

    private static String direction(int deltaX, int deltaZ) {
        if (deltaX == 0 && deltaZ < 0) {
            return "north";
        }
        if (deltaX > 0 && deltaZ < 0) {
            return "northeast";
        }
        if (deltaX > 0 && deltaZ == 0) {
            return "east";
        }
        if (deltaX > 0) {
            return "southeast";
        }
        if (deltaX == 0 && deltaZ > 0) {
            return "south";
        }
        if (deltaX < 0 && deltaZ > 0) {
            return "southwest";
        }
        if (deltaX < 0 && deltaZ == 0) {
            return "west";
        }
        return "northwest";
    }

    /** 眼下这一步的选项已经列给他、还没选。 */
    private boolean sent(ServerPlayer owner, StoryStore.View view, String actor, List<String> choices) {
        return offers.current(owner, actor)
                .equals(Optional.of(new Offer(FateRoad.state(view.progress()).getRevision(), actor, choices)));
    }

    private static List<String> choices(String chapter) {
        return switch (chapter) {
            case "reading" -> List.of("pay", "leave");
            case "escort" -> List.of("accompany");
            case "walking" -> List.of("dismiss");
            case "search" -> List.of("search", "mark");
            case "directions" -> List.of("follow");
            case "temple" -> List.of("retreat");
            case "victory" -> List.of("take");
            case "decision" -> List.of("drawn", "stilled", "later");
            default -> List.of();
        };
    }

    private boolean justListed(ServerPlayer owner) {
        Long since = listed.get(owner.getUUID());
        return since != null && owner.level().getGameTime() - since < RELIST;
    }

    /** 当面问的几步记在那个人名下，其余的不记人。 */
    private static String speaker(String chapter, String actor) {
        return List.of("reading", "escort", "walking", "temple").contains(chapter) ? actor : "";
    }

    private void present(ServerPlayer owner, StoryStore.View view, String actor) {
        String chapter = chapter(view);
        var choices = choices(chapter);
        if (choices.isEmpty()) {
            return;
        }
        String speaker = speaker(chapter, actor);
        String prompt = "";
        if (!sent(owner, view, speaker, choices)) {
            prompt = switch (chapter) {
                case "search" -> "hired";
                case "temple", "victory" -> chapter;
                case "decision" -> "read.after";
                default -> "";
            };
        }
        offer(owner, view, speaker, prompt, choices);
    }

    private void offer(ServerPlayer owner, StoryStore.View view, String actor, String prompt, List<String> choices) {
        long revision = FateRoad.state(view.progress()).getRevision();
        var guest = actor.isEmpty() ? null : actor(owner, view.progress().getFate());
        Component name = guest == null ? Component.translatable("screen.meridian_story.choice_place")
                : guest.getDisplayName();
        String nonce = offers.put(owner, actor, name, new Offer(revision, actor, choices));
        if (!prompt.isEmpty()) {
            narrate(owner, prompt);
        }
        var row = Component.empty();
        for (int index = 0; index < choices.size(); index++) {
            String key = PREFIX + choices.get(index);
            var selection = new StoryChat.Selection(nonce, revision, index);
            row.append(StoryChat.button(key, Component.translatable(key + ".hint"), ChatFormatting.GOLD,
                    selection, ACTION)).append("  ");
        }
        owner.sendSystemMessage(row);
        listed.put(owner.getUUID(), owner.level().getGameTime());
    }

    Optional<Component> choose(ServerPlayer player, StoryChat.Selection selection) {
        var round = offers.find(player, selection).orElse(null);
        if (round == null) {
            return Optional.empty();
        }
        var offer = round.offer();
        var current = store.read(player);
        if (selection.revision() != offer.revision() || selection.option() < 0
                || selection.option() >= offer.choices().size()
                || current.isEmpty() || !player.isAlive() || player.isSpectator()) {
            return Optional.of(StoryChat.unavailable());
        }
        var view = current.get();
        if (!eligible(view) || FateRoad.state(view.progress()).getRevision() != offer.revision()) {
            return Optional.of(StoryChat.changed());
        }
        Mob mob = null;
        if (!offer.actor().isEmpty()) {
            if (!offer.actor().equals(view.progress().getFate().getActor())) {
                return Optional.of(StoryChat.gone(round.name()));
            }
            mob = actor(player, view.progress().getFate());
            if (mob != null && !mob.isAlive()) {
                return Optional.of(StoryChat.gone(round.name()));
            }
            if (mob == null || !personal(player, view, mob)) {
                return Optional.of(StoryChat.tooFar(round.name()));
            }
        } else if (player.level().dimension() != Level.OVERWORLD) {
            return Optional.of(StoryChat.unavailable());
        }
        String action = offer.choices().get(selection.option());
        var obstacle = obstacle(player, view, action);
        if (obstacle.isPresent()) {
            return obstacle;
        }
        String reply = act(player, view, mob, action);
        if (reply.isEmpty()) {
            return Optional.of(StoryChat.unavailable());
        }
        Component consequence = Component.translatable(PREFIX + reply);
        if (reply.equals("poor") || reply.equals("no_site")) {
            // 付不起、一时找不到地方：什么都没做成，这一轮留着。
            return Optional.of(consequence);
        }
        return Optional.of(StoryChat.accepted(player, selection, Component.translatable(PREFIX + action),
                consequence));
    }

    /** 做不成又说得清缘由的：离东西掉落的地方太远，或该拿在手上的没拿着。 */
    private static Optional<Component> obstacle(ServerPlayer player, StoryStore.View view, String action) {
        switch (action) {
            case "search", "take", "recover", "mark" -> {
                boolean slip = !action.equals("take")
                        && (!action.equals("recover") || chapter(view).equals("directions"));
                if (letter(player, view, slip ? "slip" : "notebook")
                        .filter(found -> !nearFall(player, found.claim())).isPresent()) {
                    return Optional.of(StoryChat.tooFar(
                            Component.translatable("screen.meridian_story.choice_place")));
                }
            }
            case "follow", "drawn", "stilled", "later" -> {
                String reward = action.equals("follow") ? "slip" : "notebook";
                if (!holding(player, view, reward)) {
                    return Optional.of(Component.translatable("screen.meridian_story.choice_hold",
                            Component.translatable(StoryLetters.nameKey(FateRoad.LINE, reward))));
                }
            }
            default -> { }
        }
        return Optional.empty();
    }

    private String act(ServerPlayer player, StoryStore.View view, Mob mob, String action) {
        switch (action) {
            case "pay", "leave" -> { return answerReading(player, view, mob, action); }
            case "accompany" -> {
                if (advance(player, view, action, data -> {})) {
                    mob.setNoAi(false /* noAi */);
                    return "accompany.after";
                }
            }
            case "dismiss" -> { return dismiss(player, view, mob); }
            case "search", "take", "recover" -> {
                String reply = collect(player, view, action);
                if (action.equals("take") && !reply.isEmpty()) {
                    quest.afterNotebook(player);
                }
                return reply;
            }
            case "follow" -> {
                if (holding(player, view, "slip") && advance(player, view, action, data -> data.clearRequest())) {
                    return "follow.after";
                }
            }
            case "drawn", "stilled", "later" -> {
                if (holding(player, view, "notebook") && (action.equals("later")
                        || advance(player, view, action, data -> {}))) {
                    return action + ".after";
                }
            }
            case "mark" -> {
                if (letter(player, view, "slip").filter(l -> nearFall(player, l.claim())).isPresent()) {
                    return "mark.after";
                }
            }
            case "retreat" -> {
                if (CrisisSlot.occupied(view.crisis())) {
                    return "";
                }
                return "retreat.after";
            }
            default -> { }
        }
        return "";
    }

    private String answerReading(ServerPlayer player, StoryStore.View view, Mob mob, String action) {
        // 卦金走统一的付钱入口（走查 D16）：身上随身的铜钱、碎银都算，找零照规矩；同一次付款重试不重扣。
        // 先报价，付不起就不推进；推进成功后才结算，推进失败不扣钱。
        var money = CurrencyService.get(player.level().getServer());
        var id = CurrencyService.operationId(player.getUUID(), mob.getUUID(), READING_FEE, 1);
        CurrencyService.Quote fee = null;
        if (action.equals("pay") && money.receipt(id).isEmpty()) {
            try {
                fee = money.quote(money.player(player), money.merchant(mob), FEE);
            } catch (TradeRejected rejected) {
                return "poor";
            }
        }
        if (!advance(player, view, action, FateJourney.Builder::clearActor)) {
            return "";
        }
        if (fee != null) {
            money.settle(id, fee);
        }
        if (action.equals("pay")) {
            // 他还在跟前：付过钱听完的人，才有他伸手摸到衣领这一下。
            quest.afterReading(player, mob);
        }
        // 收摊走人，不当面消失（用户 12-15）。
        HumanoidVisitors.depart(player.level(), mob.getUUID());
        return action + ".after";
    }

    private String dismiss(ServerPlayer player, StoryStore.View view, Mob mob) {
        var exit = FateSites.feet(player.level(), mob.blockPosition().relative(player.getDirection(), RANGE));
        if (CrisisSlot.occupied(view.crisis()) || exit.isEmpty()
                || !FateSites.directlyWalkable(player.level(), mob.blockPosition(), exit.get())) {
            return "";
        }
        if (!advance(player, view, "dismiss", FateJourney.Builder::clearActor)) {
            return "";
        }
        HumanoidVisitors.depart(player.level(), mob.getUUID());
        return "dismiss.after";
    }

    private static boolean holding(ServerPlayer player, StoryStore.View view, String reward) {
        return letter(player, view, reward).filter(l -> l.matches(player.getMainHandItem())
                || l.matches(player.getOffhandItem())).isPresent();
    }

    private String collect(ServerPlayer player, StoryStore.View view, String action) {
        String reward = "notebook";
        if (action.equals("search") || chapter(view).equals("directions")) {
            reward = "slip";
        }
        var source = letter(player, view, reward);
        if (source.isEmpty() || !nearFall(player, source.get().claim())) {
            return "";
        }
        if (action.equals("recover")) {
            var gift = source.get();
            if (!gift.claim().getAwaitingDelivery() && gift.carried(player) == 0
                    && player.getInventory().add(gift.letter(1))) {
                return "recover.after";
            }
            return "";
        }
        if (action.equals("search") && !view.progress().getFate().hasTemple()) {
            var site = FateSites.temple(player);
            if (site.isEmpty() || !setTemple(player, view, site.get())) {
                return "no_site";
            }
            view = store.read(player).orElse(view);
        }
        if (!advance(player, view, action, data -> {})) {
            return "";
        }
        store.read(player).ifPresent(v -> StoryLetters.deliverPending(player, store, v.progress()));
        return action + ".after";
    }

    private boolean setTemple(ServerPlayer player, StoryStore.View view, BlockPos site) {
        var before = FateRoad.state(view.progress());
        var slip = before.getClaimsOrThrow("slip").toBuilder()
                .setLoreX(site.getX())
                .setLoreY(site.getY())
                .setLoreZ(site.getZ())
                .build();
        var nextState = before.toBuilder()
                .putClaims("slip", slip)
                .build();
        return store.change(player, current -> {
            if (!view.progress().getFate().equals(current.progress().getFate())
                    || !before.equals(FateRoad.state(current.progress()))) {
                return current.progress();
            }
            var fate = current.progress().getFate().toBuilder()
                    .setTemple(site.asLong())
                    .build();
            return current.progress().toBuilder()
                    .putLines(FateRoad.LINE, nextState)
                    .setFate(fate)
                    .build();
        });
    }

    private boolean advance(ServerPlayer owner, StoryStore.View view, String action,
                            Consumer<FateJourney.Builder> edit) {
        var before = FateRoad.state(view.progress());
        var trigger = definition.chapters().get(before.getChapter()).on().stream()
                .filter(t -> t.kind() == StoryLine.Kind.SCENE && action.equals(t.id())).findFirst();
        if (trigger.isEmpty()) {
            return false;
        }
        var branch = trigger.get().branches().get("accepted");
        return store.change(owner, current -> {
            var progress = current.progress();
            if (!eligible(current) || !before.equals(FateRoad.state(progress))) {
                return progress;
            }
            var next = StoryProgress.advance(before, action, branch, current.facts().ticks()).toBuilder()
                    .putOutcomes(before.getChapter(), action);
            if (action.equals("search") || action.equals("take")) {
                String reward = action.equals("search") ? "slip" : "notebook";
                var gift = before.getClaimsOrThrow(reward).toBuilder().setAwaitingDelivery(true /* awaiting */).build();
                next.putClaims(reward, gift);
            }
            if (action.equals("gate")) {
                int serial = Math.max(1, current.crisis().getRoadCount() + current.crisis().getSettledCount());
                var cord = Claim.newBuilder()
                        .setEncounter(serial)
                        .setChapter("walking")
                        .setDimension(owner.level().dimension().identifier().toString())
                        .setX(owner.getX())
                        .setY(owner.getY())
                        .setZ(owner.getZ())
                        .setAwaitingDelivery(true /* awaiting */)
                        .build();
                next.putClaims("cord", cord);
            }
            var fate = progress.getFate().toBuilder();
            edit.accept(fate);
            return progress.toBuilder().putLines(FateRoad.LINE, next.build()).setFate(fate.build()).build();
        });
    }

    private boolean update(ServerPlayer player, StoryStore.View before, Consumer<FateJourney.Builder> edit) {
        return store.change(player, current -> {
            var progress = current.progress();
            if (!before.progress().getFate().equals(progress.getFate())
                    || !FateRoad.state(before.progress()).equals(FateRoad.state(progress))) {
                return progress;
            }
            var fate = progress.getFate().toBuilder();
            edit.accept(fate);
            return progress.toBuilder().setFate(fate.build()).build();
        });
    }

    private static void narrate(ServerPlayer owner, String key) {
        StoryChat.narrate(owner, PREFIX + key);
    }
}
