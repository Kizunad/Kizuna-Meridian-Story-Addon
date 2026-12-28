package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import dev.kizuna.meridian.story.server.RumorRules;
import dev.kizuna.meridian.story.server.RumorRules.Cadence;
import dev.kizuna.meridian.story.server.RumorRules.Paper;
import dev.kizuna.meridian.story.server.RumorRules.Twist;
import dev.kizuna.meridian.story.server.RumorRules.Voice;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.UUID;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.WrittenBookItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 城镇地上的传言纸：有名气的人在村子里走动时，偶尔在他附近、视线外的路面上躺一张纸，写着江湖上怎么传他。
 * 走近时出一句旁白（每张纸对每人只提示一次），捡起来右键翻读。纸上的词和「江湖」窗同一个词池、同一个种子，
 * 有时说得不准。没人捡的纸一阵子后自己消失，同一片城镇同时最多一两张，本人两张之间有冷却。
 * 城镇范围用原版的村子判定（{@code ServerLevel#isVillage}），和剧情里别处认村子的是同一个入口。
 */
final class RumorPapers {
    static final String NAME = "rumor_paper";
    static final String KEY = "story.meridian_story.rumor.";
    /** 多久看一次要不要刷纸（刻）。 */
    static final int SPAWN_INTERVAL = 100;
    /** 多久看一次谁走近了纸（刻）。 */
    static final int NOTICE_INTERVAL = 10;
    /** 走近到几格内出提示。 */
    static final double NOTICE_RADIUS = 6;
    /** 刷在离本人多远的地方：近到走几步就到，远到不像凭空冒出来。 */
    static final int NEAR = 10;
    static final int FAR = 20;
    /** 同一片城镇按这个半径数已经躺着的纸。 */
    static final double TOWN_RADIUS = 48;
    /** 视线外：和视线方向夹角大于这个度数，或者中间隔着方块。 */
    static final double HIDDEN_ANGLE = 75;
    private static final int ATTEMPTS = 24;
    private static final int PERCENT = 100;
    private static final String DATA = "meridian_story_rumor";
    private static final String SUBJECT = "subject";
    private static final String VOICE = "voice";
    private static final String OPENER = "opener";
    private static final String WORDS = "words";
    private static final String TWIST = "twist";
    private static final String EMBELLISHMENT = "embellishment";
    private static final String DEED = "deed";
    private static final String NOTICED = "noticed";
    static final Item ITEM = GraveItems.register(NAME, properties -> new WrittenBookItem(properties.stacksTo(1)));
    private final StoryStore store;

    RumorPapers(StoryStore store) {
        this.store = store;
    }

    static void initialize() {
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:tools_and_utilities"));
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> output.accept(ITEM));
    }

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % NOTICE_INTERVAL == 0) {
                server.getPlayerList().getPlayers().forEach(RumorPapers::notice);
            }
            if (server.getTickCount() % SPAWN_INTERVAL == 0) {
                var random = new SplittableRandom(server.overworld().getRandom().nextLong());
                server.getPlayerList().getPlayers().forEach(player -> tick(player, random));
            }
        });
    }

    // ---- 刷纸 ----

    /** 一次检查：在村子里、有名气、冷却过了、这片城镇没满、掷中，才在视线外的路面上放一张。 */
    Optional<ItemEntity> tick(ServerPlayer player, SplittableRandom random) {
        var level = player.level();
        if (level.dimension() != Level.OVERWORLD || player.isSpectator() || !level.isVillage(player.blockPosition())) {
            return Optional.empty();
        }
        var journey = store.read(player).map(Hearsay::known);
        if (journey.isEmpty()) {
            return Optional.empty();
        }
        var renown = RumorRules.renown(journey.get());
        var cadence = Cadence.of(renown.fame());
        long now = level.getGameTime();
        var log = Log.get(level.getServer());
        if (!cadence.due(now, log.last(player.getUUID()), lying(level, player.position()), random.nextInt(PERCENT))) {
            return Optional.empty();
        }
        var words = RumorRules.words(renown, seed(player.getUUID()));
        var paper = RumorRules.compose(words, journey.get(), random);
        var spot = spot(player, random);
        if (paper.isEmpty() || spot.isEmpty()) {
            return Optional.empty();
        }
        var entity = place(level, spot.get(), create(player, paper.get()));
        log.spawned(player.getUUID(), now);
        return Optional.of(entity);
    }

    static long seed(UUID id) {
        return RumorRules.seed(id.getMostSignificantBits(), id.getLeastSignificantBits());
    }

    /** 这片城镇里已经躺着几张传言纸（谁的都算）。 */
    static int lying(ServerLevel level, Vec3 around) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(around, around).inflate(TOWN_RADIUS),
                entity -> entity.isAlive() && entity.getItem().is(ITEM)).size();
    }

    /** 放下一张纸：不原地冒出来，所以位置由调用方挑在视线外；没人捡的话十分钟后自己消失。 */
    static ItemEntity place(ServerLevel level, BlockPos spot, ItemStack stack) {
        var entity = new ItemEntity(level, spot.getX() + 0.5, spot.getY() + 0.05, spot.getZ() + 0.5, stack, 0, 0, 0);
        entity.setExtendedLifetime();
        level.addFreshEntity(entity);
        return entity;
    }

    /** 本人附近、村子里、视线外的一块地面；先找路面（土径），找不到再退到平常的地面。 */
    static Optional<BlockPos> spot(ServerPlayer player, SplittableRandom random) {
        var level = player.level();
        var fallback = Optional.<BlockPos>empty();
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            double angle = random.nextDouble() * Mth.TWO_PI;
            int distance = NEAR + random.nextInt(FAR - NEAR + 1);
            int x = Mth.floor(player.getX() + Math.cos(angle) * distance);
            int z = Mth.floor(player.getZ() + Math.sin(angle) * distance);
            if (!level.isLoaded(new BlockPos(x, player.getBlockY(), z))) {
                continue;
            }
            var spot = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
            if (!ground(level, spot) || !level.isVillage(spot) || !hidden(player, spot)) {
                continue;
            }
            if (level.getBlockState(spot.below()).is(Blocks.DIRT_PATH)) {
                return Optional.of(spot);
            }
            if (fallback.isEmpty()) {
                fallback = Optional.of(spot);
            }
        }
        return fallback;
    }

    private static boolean ground(ServerLevel level, BlockPos spot) {
        var below = level.getBlockState(spot.below());
        return level.getBlockState(spot).isAir() && below.isFaceSturdy(level, spot.below(), Direction.UP)
                && below.getFluidState().isEmpty();
    }

    /** 本人看不见那一块：在视线侧后方，或者中间隔着方块。 */
    static boolean hidden(ServerPlayer player, BlockPos spot) {
        var eye = player.getEyePosition();
        var target = Vec3.atBottomCenterOf(spot).add(0, 0.1, 0);
        var toward = target.subtract(eye).normalize();
        double cos = toward.dot(player.getViewVector(1));
        if (cos < Math.cos(Math.toRadians(HIDDEN_ANGLE))) {
            return true;
        }
        var hit = player.level().clip(new ClipContext(eye, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE,
                player));
        return hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(spot.below());
    }

    // ---- 纸本身 ----

    /** 写一张关于本人的纸：纸上存口吻、词键和准不准，页面在这里按语言键拼好，翻读时按读者的语言显示。 */
    static ItemStack create(ServerPlayer subject, Paper paper) {
        var stack = new ItemStack(ITEM);
        var data = new CompoundTag();
        var rumor = new CompoundTag();
        rumor.putString(SUBJECT, subject.getStringUUID());
        rumor.putString(VOICE, paper.voice().key);
        rumor.putInt(OPENER, paper.opener());
        var words = new ListTag();
        paper.words().forEach(word -> words.add(StringTag.valueOf(word)));
        rumor.put(WORDS, words);
        rumor.putString(TWIST, paper.twist().key);
        rumor.putInt(EMBELLISHMENT, paper.embellishment());
        rumor.putString(DEED, paper.deed());
        rumor.put(NOTICED, new ListTag());
        data.put(DATA, rumor);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        // 书里的标题和作者只能存死一种语言，都留空：标题走物品名，作者写进物品说明，两处都按读者的语言显示。
        stack.set(DataComponents.ITEM_NAME, Component.translatable(KEY + "paper.title"));
        var lines = new ArrayList<Component>();
        lines.add(Component.translatable("book.byAuthor",
                        Component.translatable(KEY + "paper.author." + paper.voice().key))
                .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false)));
        lines.addAll(stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines());
        stack.set(DataComponents.LORE, new ItemLore(lines));
        stack.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough(""), "",
                0, List.of(Filterable.passThrough(page(StoryFabric.nicknames.styled(subject), paper))), true /* resolved */));
        return stack;
    }

    /** 一页：开头套话、说法（两三个词，说大一档时换一种句式）、可有可无的一句添油加醋。 */
    static Component page(Component subject, Paper paper) {
        String voice = paper.voice().key;
        var page = Component.translatable(KEY + "paper.opener." + voice + "." + paper.opener(), subject);
        if (!paper.deed().isEmpty()) {
            return page.append("\n\n").append(Component.translatable(KEY + "paper.deed." + paper.deed()));
        }
        var words = paper.words().stream().map(RumorPapers::word).toArray();
        String claim = paper.twist() == Twist.INFLATED ? "paper.claim.inflated." : "paper.claim.";
        page.append("\n\n").append(Component.translatable(KEY + claim + paper.words().size(), words));
        if (paper.embellishment() > 0) {
            page.append("\n\n").append(Component.translatable(
                    KEY + "paper.embellishment." + voice + "." + paper.embellishment()));
        }
        return page;
    }

    static Component word(String id) {
        return Component.translatable(KEY + "word." + id);
    }

    /** 这张纸上存的内容；不是传言纸给空。 */
    static Optional<Paper> paper(ItemStack stack) {
        var rumor = rumor(stack);
        if (rumor.isEmpty()) {
            return Optional.empty();
        }
        var tag = rumor.get();
        var words = new ArrayList<String>();
        tag.getListOrEmpty(WORDS).forEach(word -> word.asString().ifPresent(words::add));
        var voice = Voice.of(tag.getStringOr(VOICE, ""));
        var twist = Twist.of(tag.getStringOr(TWIST, ""));
        if (voice.isEmpty() || twist.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Paper(voice.get(), tag.getIntOr(OPENER, 1), words, twist.get(),
                tag.getIntOr(EMBELLISHMENT, 0), tag.getStringOr(DEED, "")));
    }

    /** 这张纸写的是谁。 */
    static Optional<UUID> subject(ItemStack stack) {
        return rumor(stack).map(tag -> tag.getStringOr(SUBJECT, "")).filter(id -> !id.isEmpty()).map(UUID::fromString);
    }

    private static Optional<CompoundTag> rumor(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (!stack.is(ITEM) || data == null) {
            return Optional.empty();
        }
        var tag = data.copyTag().getCompoundOrEmpty(DATA);
        return tag.isEmpty() ? Optional.empty() : Optional.of(tag);
    }

    // ---- 走近时的提示 ----

    /** 本人几格内躺着的传言纸，他还没被提示过的，提示一句并记在纸上；同一张纸对同一人只提示一次。 */
    static void notice(ServerPlayer player) {
        if (player.isSpectator()) {
            return;
        }
        var near = player.level().getEntitiesOfClass(ItemEntity.class,
                player.getBoundingBox().inflate(NOTICE_RADIUS), entity -> entity.isAlive() && entity.getItem().is(ITEM)
                        && entity.distanceTo(player) <= NOTICE_RADIUS);
        for (var entity : near) {
            if (mark(entity, player.getUUID())) {
                StoryChat.narrate(player, KEY + "notice");
                // 一次只提示一张：两张挨着时走近只听一句，下一张等下一轮。
                return;
            }
        }
    }

    /** 在纸上记下这人已经被提示过；已经记过的返回假。记在纸上而不是另开表，纸没了记号跟着没。 */
    static boolean mark(ItemEntity entity, UUID reader) {
        var stack = entity.getItem();
        var rumor = rumor(stack);
        if (rumor.isEmpty()) {
            return false;
        }
        var tag = rumor.get();
        var noticed = tag.getListOrEmpty(NOTICED);
        var id = StringTag.valueOf(reader.toString());
        if (noticed.contains(id)) {
            return false;
        }
        var next = noticed.copy();
        next.add(id);
        tag.put(NOTICED, next);
        var data = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        data.put(DATA, tag);
        var marked = stack.copy();
        marked.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        entity.setItem(marked);
        return true;
    }

    /** 被提示过的人：验收用。 */
    static List<String> noticed(ItemStack stack) {
        var ids = new ArrayList<String>();
        rumor(stack).ifPresent(tag -> tag.getListOrEmpty(NOTICED).forEach(id -> id.asString().ifPresent(ids::add)));
        return ids;
    }

    // ---- 冷却记录 ----

    /** 每人上一张传言纸刷出的游戏刻，随世界保存：重登不重置冷却。 */
    static final class Log extends SavedData {
        private static final Codec<Log> CODEC = Codec.unboundedMap(Codec.STRING, Codec.LONG)
                .xmap(Log::new, log -> log.last);
        private static final SavedDataType<Log> TYPE = new SavedDataType<>(
                Identifier.parse("meridian_story:rumor_papers"), () -> new Log(Map.of()), CODEC, null);
        private final Map<String, Long> last;

        private Log(Map<String, Long> saved) {
            last = new HashMap<>(saved);
        }

        static Log get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(TYPE);
        }

        long last(UUID player) {
            return last.getOrDefault(player.toString(), -1L);
        }

        void spawned(UUID player, long now) {
            last.put(player.toString(), now);
            setDirty();
        }

        /** 验收用：清掉某人的冷却。 */
        void forget(UUID player) {
            if (last.remove(player.toString()) != null) {
                setDirty();
            }
        }
    }
}
