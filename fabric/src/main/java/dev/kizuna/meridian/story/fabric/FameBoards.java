package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.sounds.MeridianSounds;
import dev.kizuna.meridian.story.server.BoardRules;
import dev.kizuna.meridian.story.server.BoardRules.Kind;
import dev.kizuna.meridian.story.server.BoardRules.Notice;
import dev.kizuna.meridian.story.server.RumorRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundOpenBookPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

/**
 * 村钟旁的榜文牌：每座有钟的村子一块告示板；右键各人看到的是关于自己的那张榜文，
 * 用翻书的界面读。路上茶棚那块告示牌右键也一样，牌上原来的字不动。榜文的种类和词在 {@link BoardRules}。
 * 牌子只放一次，位置记进存档；被拆了不再补。别的仓（镇）模板里自带的告示板经
 * {@link dev.kizuna.meridian.story.api.NoticeBoards} 登记后右键也能看；玩家自己放的告示板不登记，看不到。
 */
final class FameBoards {
    static final String KEY = "story.meridian_story.board.";
    static final Block BOARD = TownBoard.BLOCK;
    private static final int INTERVAL = 20;
    /** 玩家离村钟这么近才去看要不要放牌子。 */
    static final int VILLAGE = 48;
    /** 牌子离钟最近、最远几格，上下最多差几格。 */
    private static final int NEAREST = 2;
    private static final int FARTHEST = 4;
    private static final int RISE = 2;
    /** 找不到合适的地方，就放在钟正南这么远。 */
    private static final int FALLBACK = 2;
    /** 指路的路标和钟边三位当事人站的地方，四周这么多格不放。 */
    private static final int CLEARANCE = 2;
    /** 走到这么近提示一次；走出 LEFT 再回来才会再提示。 */
    static final double NEAR = 6;
    private static final double LEFT = 8;
    private static final int SCRAPS = 8;

    private final StoryStore store;
    /** 玩家 → 眼下已经提示过的那块牌子。 */
    private final Map<UUID, BlockPos> hinted = new HashMap<>();

    FameBoards(StoryStore store) {
        this.store = store;
    }

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % INTERVAL == 0) {
                server.overworld().players().forEach(player -> {
                    raise(player);
                    hint(player);
                });
            }
        });
        UseBlockCallback.EVENT.register((user, level, hand, hit) -> {
            if (user instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND && !player.isSpectator()
                    && board(player.level(), hit.getBlockPos())) {
                open(player, hit.getBlockPos());
                return InteractionResult.SUCCESS_SERVER;
            }
            return InteractionResult.PASS;
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> hinted.clear());
    }

    void leave(ServerPlayer player) {
        hinted.remove(player.getUUID());
    }

    // ---- 立牌子 ----

    /** 玩家在村子里：附近的村钟还没立过牌子就立一块；一座村子几口钟也只立一块。 */
    void raise(ServerPlayer player) {
        var level = player.level();
        if (level.dimension() != Level.OVERWORLD || player.isSpectator() || !level.isVillage(player.blockPosition())) {
            return;
        }
        var bells = level.getPoiManager().findAll(type -> type.is(PoiTypes.MEETING), level::isLoaded,
                        player.blockPosition(), VILLAGE, PoiManager.Occupancy.ANY)
                .filter(bell -> new WuxiaVillage(bell).present(level))
                .sorted(Comparator.comparingDouble(bell -> bell.distSqr(player.blockPosition()))).toList();
        var posted = Posted.get(level);
        posted.boards.stream().filter(board -> board.at().closerThan(player.blockPosition(), VILLAGE))
                .forEach(board -> renew(level, board));
        for (var bell : bells) {
            if (posted.boards.stream().noneMatch(board -> board.covers(bell))) {
                spot(level, bell).ifPresent(at -> {
                    place(level, at, bell);
                    posted.add(new Board(bell, at));
                });
            }
        }
    }

    /**
     * 钟 4 格内立得住的一格：不放东边（起点村的路标在那侧），离路标和三位当事人站的地方至少 2 格；
     * 背后靠着实心方块的优先，其次离钟近的。没有就放钟正南 2 格；那里也占着就先不放，下回再看。
     */
    static Optional<BlockPos> spot(ServerLevel level, BlockPos bell) {
        var taken = new ArrayList<BlockPos>();
        taken.add(bell.offset(JianghuLayout.POST_GAP, 0, 0));
        JianghuLayout.get(level).waymarks().forEach(taken::add);
        for (var contact : Contact.values()) {
            taken.add(bell.relative(WuxiaVillage.side(contact), WuxiaVillage.STANDOFF));
        }
        var found = new ArrayList<BlockPos>();
        for (int x = -FARTHEST; x <= FARTHEST; x++) {
            for (int z = -FARTHEST; z <= FARTHEST; z++) {
                int out = Math.max(Math.abs(x), Math.abs(z));
                if (out < NEAREST || x > 0 && x >= Math.abs(z)) {
                    continue;
                }
                for (int y = -RISE; y <= RISE; y++) {
                    var at = bell.offset(x, y, z);
                    if (free(level, at) && taken.stream().noneMatch(other ->
                            Math.max(Math.abs(other.getX() - at.getX()), Math.abs(other.getZ() - at.getZ())) < CLEARANCE)) {
                        found.add(at);
                    }
                }
            }
        }
        var best = found.stream().min(Comparator.comparing((BlockPos at) -> !backed(level, at, bell))
                .thenComparing(at -> at.distSqr(bell)).thenComparing(BlockPos::asLong));
        if (best.isPresent()) {
            return best;
        }
        var south = bell.south(FALLBACK);
        for (int y = RISE; y >= -RISE; y--) {
            if (free(level, south.above(y))) {
                return Optional.of(south.above(y));
            }
        }
        return Optional.empty();
    }

    private static boolean free(ServerLevel level, BlockPos at) {
        if (!level.isLoaded(at)) {
            return false;
        }
        var here = level.getBlockState(at);
        return here.canBeReplaced() && here.getFluidState().isEmpty() && level.getBlockState(at.above()).isAir()
                && level.getBlockState(at.below()).isFaceSturdy(level, at.below(), Direction.UP);
    }

    /** 背对钟的那一面靠着实心方块。 */
    private static boolean backed(ServerLevel level, BlockPos at, BlockPos bell) {
        var away = Direction.getApproximateNearest(at.getX() - bell.getX(), 0, at.getZ() - bell.getZ());
        var behind = at.relative(away);
        return level.getBlockState(behind).isFaceSturdy(level, behind, away.getOpposite());
    }

    /** 立一块，贴榜文的一面朝钟。 */
    private static void place(ServerLevel level, BlockPos at, BlockPos bell) {
        TownBoardBlock.place(level, at, Direction.getApproximateNearest(bell.getX() - at.getX(), 0,
                bell.getZ() - at.getZ()));
    }

    /** 早先立的是一块写着题头的云杉木告示牌：还在原处、头顶空着，就换成告示板；拆了的不补。 */
    private static void renew(ServerLevel level, Board board) {
        if (level.isLoaded(board.at()) && level.getBlockState(board.at()).is(Blocks.SPRUCE_SIGN)
                && level.getBlockState(board.at().above()).isAir()
                && level.getBlockEntity(board.at()) instanceof SignBlockEntity sign
                && sign.getFrontText().getMessage(1, false /* filtered */).getContents()
                        instanceof TranslatableContents head && head.getKey().equals(KEY + "head")) {
            place(level, board.at(), board.bell());
        }
    }

    // ---- 看榜文 ----

    /** 这里是不是看得到榜文的牌子：村钟旁立的，或者路上茶棚里的。 */
    static boolean board(ServerLevel level, BlockPos at) {
        if (level.dimension() != Level.OVERWORLD || !readable(level, at)) {
            return false;
        }
        var base = TownBoardBlock.base(level, at);
        return Posted.get(level).boards.stream().anyMatch(board -> board.at().equals(base))
                || JianghuLayout.get(level).pavilionSigns().contains(at);
    }

    /** 告示板，或者一块告示牌（路亭里那块，还有没换下来的旧牌子）。 */
    private static boolean readable(ServerLevel level, BlockPos at) {
        return level.getBlockState(at).is(BOARD) || level.getBlockEntity(at) instanceof SignBlockEntity;
    }

    /** 眼下贴着的、关于这个人的榜文；没有名气就没有。 */
    Optional<Notice> notice(ServerPlayer player) {
        return store.read(player).map(view -> RumorRules.renown(Hearsay.known(view)))
                .flatMap(renown -> BoardRules.notice(renown, RumorPapers.seed(player.getUUID())));
    }

    /** 榜上贴的是不是拿他的悬赏：赏金客照这个来，和本人翻开看到的是同一张。 */
    boolean wanted(ServerPlayer player) {
        return notice(player).filter(notice -> notice.kind() == Kind.BOUNTY).isPresent();
    }

    /** 本人右键看到的那一页。 */
    Component page(ServerPlayer player) {
        var notice = notice(player);
        if (notice.isEmpty()) {
            return Component.translatable(KEY + "none");
        }
        var words = notice.get().words().stream().map(RumorPapers::word).toList();
        // 毁誉参半的写法里褒贬两个词分开说，其余的并成一处（「忠义、守信」）。
        var said = notice.get().kind() == Kind.DISPUTED || words.size() == 1 ? words
                : List.of(Component.translatable(KEY + "words", words.toArray()));
        var args = new ArrayList<Object>();
        args.add(StoryFabric.nicknames.styled(player));
        args.addAll(said);
        return Component.translatable(KEY + notice.get().kind().key + "." + notice.get().variant(), args.toArray());
    }

    /**
     * 用原版翻书界面读这一页，和传言纸同一个界面。客户端只会翻手里的书，所以先让它以为主手那格是这本，
     * 叫它翻开，再把那格原来的东西发回去；服务端的背包从头到尾没动过。
     */
    private void open(ServerPlayer player, BlockPos at) {
        var pages = new ArrayList<Filterable<Component>>();
        pages.add(Filterable.passThrough(page(player)));
        // 有镇讯就翻到第二页：离这块牌子最近的那座新镇在哪个方向。
        TownNewsData.page(player.level(), at).ifPresent(news -> pages.add(Filterable.passThrough(news)));
        var book = new ItemStack(Items.WRITTEN_BOOK);
        book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough(""), "", 0,
                List.copyOf(pages), true /* resolved */));
        int slot = player.getInventory().getSelectedSlot();
        player.connection.send(new ClientboundSetPlayerInventoryPacket(slot, book));
        player.connection.send(new ClientboundOpenBookPacket(InteractionHand.MAIN_HAND));
        player.connection.send(new ClientboundSetPlayerInventoryPacket(slot, player.getMainHandItem().copy()));
    }

    // ---- 走近时的提示 ----

    /** 牌子上有本人的榜文：走近时抖几片纸屑、响一声翻纸，只有本人看见听见；走开再回来才有下一次。 */
    boolean hint(ServerPlayer player) {
        var level = player.level();
        var last = hinted.get(player.getUUID());
        if (last != null && last.closerToCenterThan(player.position(), LEFT)) {
            return false;
        }
        hinted.remove(player.getUUID());
        if (level.dimension() != Level.OVERWORLD || player.isSpectator()) {
            return false;
        }
        var near = new ArrayList<BlockPos>();
        Posted.get(level).boards.forEach(board -> near.add(board.at()));
        near.addAll(JianghuLayout.get(level).pavilionSigns());
        var at = near.stream().filter(spot -> spot.closerToCenterThan(player.position(), NEAR)
                && readable(level, spot)).findFirst();
        if (at.isEmpty() || notice(player).isEmpty()) {
            return false;
        }
        hinted.put(player.getUUID(), at.get());
        var face = Vec3.atCenterOf(at.get()).add(0, level.getBlockState(at.get()).is(BOARD) ? 0.6 : 0.3, 0);
        level.sendParticles(player, new ItemParticleOption(ParticleTypes.ITEM, Items.PAPER), false /* force */,
                false /* alwaysShow */, face.x, face.y, face.z, SCRAPS, 0.25, 0.15, 0.25, 0.02);
        player.connection.send(new ClientboundSoundPacket(Holder.direct(MeridianSounds.get("ui.scroll.open")), SoundSource.BLOCKS,
                face.x, face.y, face.z, 1, 1, level.getRandom().nextLong()));
        return true;
    }

    // ---- 存档 ----

    /**
     * 一块看得到榜文的牌子。
     * @param bell 村钟旁立的那块是钟的位置；别的仓登记的（镇里模板自带的）就是牌子自己的位置
     * @param at   牌子（告示板的下半格）
     * @param area 登记时给的聚落范围：范围里的村钟不再自动立牌（0.1.1 存档里的牌子没有）
     */
    record Board(BlockPos bell, BlockPos at, Optional<net.minecraft.world.level.levelgen.structure.BoundingBox> area) {
        private static final Codec<Board> CODEC = RecordCodecBuilder.create(fields -> fields.group(
                BlockPos.CODEC.fieldOf("bell").forGetter(Board::bell),
                BlockPos.CODEC.fieldOf("at").forGetter(Board::at),
                net.minecraft.world.level.levelgen.structure.BoundingBox.CODEC.optionalFieldOf("area").forGetter(Board::area)
        ).apply(fields, Board::new));

        Board(BlockPos bell, BlockPos at) {
            this(bell, at, Optional.empty());
        }

        /** 这口钟旁边不用再立：离已有的牌子的钟不到 {@link #VILLAGE} 格，或者落在登记过的聚落范围里。 */
        boolean covers(BlockPos otherBell) {
            return bell.closerThan(otherBell, VILLAGE) || area.map(box -> box.isInside(otherBell)).orElse(false);
        }
    }

    /**
     * 别的仓登记一块看得到榜文的告示板（镇里模板自带的那种），area 是它所在聚落的范围：范围里的村钟不再自动立牌。
     * 同一格登记过就不再记。只在服务端主线程调。
     */
    static boolean registerBoard(ServerLevel level, BlockPos at, net.minecraft.world.level.levelgen.structure.BoundingBox area) {
        var posted = Posted.get(level);
        var base = TownBoardBlock.base(level, at);
        if (posted.boards.stream().anyMatch(board -> board.at().equals(base))) {
            return false;
        }
        posted.add(new Board(base, base, Optional.of(area)));
        return true;
    }

    /** 立过的牌子。拆了也留着这一条，免得再补。 */
    static final class Posted extends SavedData {
        private static final Codec<Posted> CODEC = Board.CODEC.listOf().xmap(Posted::new, posted -> posted.boards);
        private static final SavedDataType<Posted> TYPE = new SavedDataType<>(
                Identifier.parse("meridian_story:fame_boards"), () -> new Posted(List.of()), CODEC, null);
        final List<Board> boards;

        private Posted(List<Board> saved) {
            boards = new ArrayList<>(saved);
        }

        static Posted get(ServerLevel level) {
            return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
        }

        void add(Board board) {
            boards.add(board);
            setDirty();
        }
    }
}
