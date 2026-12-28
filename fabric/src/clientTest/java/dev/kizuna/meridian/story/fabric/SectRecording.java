package dev.kizuna.meridian.story.fabric;

import static org.apache.commons.lang3.Validate.isTrue;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.NpcReactRecording.View;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Bequest;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.SectRecord;
import dev.kizuna.meridian.story.server.SectRules;
import dev.kizuna.meridian.story.server.SectRules.Answer;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.Vec3;

/**
 * 白苇馆拜师的真客户端录像（-PstoryScene=sect）：递帖拜师、挂名牌、弟子房、学式和点拨、接慢掌、给抄本、执事来问、灵牌上香。
 * 馆按江湖布局登记、整座放在超平坦地上，走的都是正式流程；机位钉在旁边，镜头实体仍是玩家本人，两个人都入画。
 * 每刻一帧存到 -PstoryFramesDir（不给就是 ../sect-frames）/&lt;段&gt;/，frames.tsv 记世界刻和两人正在播的剪辑；哪一段没拍好记进 problems.txt，接着拍下一段。
 */
public final class SectRecording implements FabricClientGameTest {
    private static final Path FRAMES = Path.of(System.getProperty("meridian.story.frames", "../sect-frames"));
    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final int FOV = 55;
    private static final int RENDER_CHUNKS = 6;
    private static final int SETTLE = 30;
    /** 等一件事发生最多这么多刻。 */
    private static final int PATIENCE = 1600;
    /** 一遍使完、收势、冷却都过去。 */
    private static final int ROUND = 80;
    private static final String FIRST = "meridian_story:reed_thrust";
    private static final String HALL = "baiwei_guan";
    /** 模板地面在第 2 层，对齐超平坦草皮（y −61）。 */
    private static final BlockPos ORIGIN = new BlockPos(200, -63, 0);
    /** 院子当中、他站的那一格（模板坐标）。 */
    private static final BlockPos YARD = new BlockPos(38, 3, 32);
    private static final Vec3 YARD_LENS = new Vec3(40.2, 6.2, 37.6);
    /** 问话和上香各在远处另找一块地。 */
    private static final BlockPos OPEN_GROUND = new BlockPos(-600, -60, 0);
    private static final BlockPos CAVE = new BlockPos(-1200, -60, 0);
    /** 只拍手里拿东西的三段：递帖、挂牌、执事记账。 */
    private static final String HANDS = "sect-hands";
    private static volatile View view;
    private final List<String> problems = new ArrayList<>();
    private ClientGameTestContext context;
    private TestServerContext host;

    /** 钉住的机位；没在拍时为空。 */
    public static View view() {
        return view;
    }

    private interface Script {
        void run(Reel reel);
    }

    @Override
    public void runTest(ClientGameTestContext client) {
        String scene = System.getProperty("meridian.story.scene");
        if (!"sect".equals(scene) && !HANDS.equals(scene)) {
            return;
        }
        context = client;
        try (var world = client.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            host = world.getServer();
            Files.createDirectories(FRAMES);
            prepare();
            film("bow", this::bow, "pupil_present_card", "gesture_guan_accept_card", "pupil_bow_master");
            film("plate", this::plate, "gesture_guan_hang_plate");
            if (HANDS.equals(scene)) {
                film("steward", this::steward, "gesture_steward_address", "gesture_steward_note");
                finish();
                return;
            }
            film("dorm", this::dorm);
            film("lesson", this::lesson, "idle_guan_watch", "gesture_guan_receive_blade", "gesture_guan_approve");
            film("palm", this::palm, "gesture_guan_slow_palm");
            film("copy", this::copy, "gesture_guan_give_copy");
            film("steward", this::steward, "gesture_steward_address", "gesture_steward_note");
            film("tribute", this::tribute, "pupil_offer_incense");
            finish();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            view = null;
        }
    }

    private void finish() throws IOException {
        Files.writeString(FRAMES.resolve("problems.txt"), String.join("\n", problems) + "\n");
        isTrue(problems.isEmpty(), "有几段没拍好：\n%s", String.join("\n", problems));
        Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
    }

    private void prepare() {
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        host.runCommand("gamerule spawn_monsters false");
        host.runCommand("gamemode survival @a");
        host.runCommand("effect give @a saturation infinite 255 true");
        host.runOnServer(server -> {
            var player = player(server);
            run(server, "meridian debug origin set " + player.getScoreboardName() + " " + PhysiqueScene.ORDINARY);
            var level = server.overworld();
            var template = level.getStructureManager().get(JianghuPlan.template(HALL)).orElseThrow();
            var size = template.getSize();
            for (int x = -16; x < size.getX() + 16; x += 16) {
                for (int z = -16; z < size.getZ() + 16; z += 16) {
                    level.getChunkAt(ORIGIN.offset(x, 0, z));
                }
            }
            template.placeInWorld(level, ORIGIN, ORIGIN, new StructurePlaceSettings(), RandomSource.create(0),
                    Block.UPDATE_CLIENTS);
            // 馆记进江湖布局，算已经放完：弟子房和名牌只在布局里的馆才有。
            var centre = ORIGIN.offset(YARD);
            var layout = JianghuLayout.get(level);
            layout.adopt(new JianghuPlan.Result(List.of(new JianghuPlan.Node(HALL, centre)), List.of(),
                    List.of(new JianghuPlan.Piece(JianghuPlan.Piece.SITE, HALL, ORIGIN, Rotation.NONE, 0, -1)),
                    Optional.empty(), 0));
            var piece = layout.pieces().getFirst();
            piece.pending.clear();
            piece.swept = true;
            WuxiaHall.assign(level, centre);
        });
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            client.options.fov().set(FOV);
            client.options.renderDistance().set(RENDER_CHUNKS);
            client.options.broadcastOptions();
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        waitFor("剧情进度没接上", server -> StoryChat.wuxia.records.read(player(server)).isPresent()
                && CrisisEncounters.current(player(server)).isPresent());
        host.runOnServer(server -> StoryChat.wuxia.records.change(player(server), (journey, day) ->
                WuxiaRules.start(journey, WuxiaRules.Path.SWORD, WuxiaRules.Path.SWORD.aptitude)
                        .flatMap(WuxiaRules::introduce)
                        .map(next -> next.toBuilder().setMorality(SectRules.MORALITY).build())));
        // 岗位没人看得见他才现身：先背对着站。
        put(new Vec3(46.5, 4, 32.5), new Vec3(60, 5, 32.5));
        waitFor("关泊声没到场", server -> WuxiaHall.actor(server.overworld()).isPresent());
    }

    // ---- 各段 ----

    private void bow(Reel reel) {
        stand(2.4);
        lens(YARD_LENS, new Vec3(39.8, 5.1, 32.5));
        reel.roll(20);
        reel.server(server -> {
            var player = player(server);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(SectItems.CARD));
            UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, guan(server),
                    null);
        });
        reel.check("没收下拜帖", server -> StoryChat.wuxia.hall.house.member(player(server)));
        reel.until("礼没行完", server -> !StoryChat.wuxia.hall.house.welcoming());
        reel.roll(20);
    }

    private void plate(Reel reel) {
        var house = StoryChat.wuxia.hall.house;
        stand(4);
        lens(YARD_LENS, new Vec3(39.8, 5.1, 32.5));
        reel.until("他没动身去挂名牌", server -> house.plates.away());
        reel.follow = true;
        reel.until("名牌没挂上", server -> SectQuarters.get(server).pupil(player(server).getUUID())
                .filter(SectQuarters.Pupil::hung).isPresent());
        reel.until("挂完没回来", server -> !house.plates.away());
        reel.follow = false;
        // 近看墙上那一块。
        lens(new Vec3(33.6, 6.7, 11.5), new Vec3(31.1, 6.5, 11.5));
        put(new Vec3(35.5, 5, 11.5), new Vec3(31, 6.5, 11.5));
        context.waitTicks(SETTLE);
        reel.roll(40);
    }

    private void dorm(Reel reel) {
        // 走远、背对着，弟子房才盖；盖好再回来看外面、看屋里。
        put(new Vec3(70.5, 4, 32.5), new Vec3(90, 5, 32.5));
        waitFor("弟子房没盖", server -> {
            var level = server.overworld();
            return level.getBlockState(ORIGIN.offset(SectQuarters.CORNER).offset(1, 1, 2))
                    .is(net.minecraft.tags.BlockTags.BEDS);
        });
        put(new Vec3(20.5, 4, 10.5), new Vec3(10, 5, 10.5));
        lens(new Vec3(26.5, 8.5, 15.5), new Vec3(13, 6, 10.5));
        context.waitTicks(SETTLE);
        reel.roll(40);
        put(new Vec3(14.5, 4.1, 10.5), new Vec3(8, 5, 10.5));
        lens(new Vec3(16.3, 6.3, 11.8), new Vec3(8.5, 4.6, 9.8));
        context.waitTicks(SETTLE);
        reel.roll(40);
    }

    private void lesson(Reel reel) {
        begin(SectRecord.newBuilder());
        stand(3);
        lens(YARD_LENS, new Vec3(39.8, 5.1, 32.5));
        reel.roll(10);
        reel.server(server -> StoryChat.wuxia.hall.house.pick(player(server), guan(server), SectHouse.LEARN));
        // 看他比划完、收剑、负手站定。
        reel.roll(SectHouse.SHOWN + 40);
        for (int pass = 0; pass < 2; pass++) {
            stand(4.5);
            reel.server(server -> practise(server, FIRST));
            int want = (pass + 1) * 100;
            reel.until("第 " + (pass + 1) + " 遍没算", server -> record(server).getInsight() >= want);
            reel.roll(ROUND);
        }
        stand(1.6);
        reel.server(server -> practise(server, FIRST));
        reel.until("最后一遍没过", server -> record(server).getPassedList().contains(FIRST));
        reel.roll(70);
    }

    private void palm(Reel reel) {
        var house = StoryChat.wuxia.hall.house;
        begin(SectRecord.newBuilder().addAllPassed(host.computeOnServer(server -> List.copyOf(SectHouse.forms()
                .subList(0, SectHouse.forms().indexOf(SectHouse.GUARD)))))
                .addAllCopies(SectHouse.VOLUMES));
        stand(1.2);
        lens(new Vec3(39.4, 5.9, 36.2), new Vec3(39.2, 5.0, 32.5));
        reel.server(server -> house.pick(player(server), guan(server), SectHouse.LEARN));
        reel.roll(SectHouse.SHOWN);
        stand(1.2);
        // 头一掌不架：停在身前。第二掌看准了架住。
        reel.until("他没推掌", server -> house.palm() > 0);
        reel.until("头一掌没收", server -> house.palm() < 0);
        stand(1.2);
        reel.until("第二掌没收到腰侧", server -> house.palm() >= SectHouse.PALM_CHAMBER);
        reel.server(server -> practise(server, SectHouse.GUARD));
        reel.until("架住一掌没算", server -> record(server).getInsight() > 0);
        reel.roll(70);
        reel.server(server -> house.dismiss(server));
    }

    private void copy(Reel reel) {
        // 上卷只差最后一式的最后一遍：使到他身上，学完给抄本。
        var forms = host.computeOnServer(server -> dev.kizuna.meridian.technique.fabric.TechniqueFabric.service()
                .registry().findVolume(SectHouse.VOLUMES.getFirst()).orElseThrow().getTechniquesList().stream()
                .map(form -> form.getId()).toList());
        String last = forms.getLast();
        begin(SectRecord.newBuilder().addAllPassed(forms.subList(0, forms.size() - 1)).addAllTaught(forms)
                .setLesson(last).setInsight(200));
        stand(1.6);
        lens(YARD_LENS, new Vec3(39.4, 5.1, 32.5));
        reel.server(server -> StoryChat.wuxia.hall.house.pick(player(server), guan(server), SectHouse.LEARN));
        reel.roll(SectHouse.SHOWN + 20);
        stand(1.6);
        reel.server(server -> practise(server, last));
        reel.until("没给抄本", server -> record(server).getCopiesList().contains(SectHouse.VOLUMES.getFirst()));
        reel.roll(70);
        reel.check("手里没有抄本", server -> player(server).getInventory().contains(stack ->
                SectItems.pupil(stack).isPresent()));
    }

    private void steward(Reel reel) {
        var desk = StoryChat.wuxia.steward;
        host.runOnServer(server -> {
            StoryChat.wuxia.hall.house.dismiss(server);
            server.overworld().getChunkAt(OPEN_GROUND);
            place(player(server), Vec3.atBottomCenterOf(OPEN_GROUND), Vec3.atCenterOf(OPEN_GROUND.east(10)));
            player(server).setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            StoryChat.wuxia.sect.change(player(server), (old, now) -> Optional.of(SectRecord.newBuilder()
                    .setSect(SectRules.BAIWEI).setStewardAt(1).build()));
        });
        waitFor("执事没走到", server -> desk.waiting(player(server).getUUID()).isPresent());
        reel.actor = host.computeOnServer(server -> desk.waiting(player(server).getUUID()).orElseThrow());
        host.runOnServer(server -> {
            var player = player(server);
            var guest = server.overworld().getEntity(reel.actor).position();
            place(player, player.position(), guest.add(0, 1.6, 0));
            var line = guest.subtract(player.position()).multiply(1, 0, 1).normalize();
            var middle = guest.add(player.position()).scale(0.5);
            aim(middle.add(line.z * 4.2, 1.9, -line.x * 4.2), middle.add(0, 1, 0));
        });
        reel.roll(110);
        reel.server(server -> {
            var player = player(server);
            isTrue(desk.selection(player.getUUID(), Answer.ADMIT).flatMap(pick -> desk.choose(player, pick))
                    .isPresent(), "认下没被受理");
        });
        reel.roll(200);
    }

    private void tribute(Reel reel) {
        var scene = host.computeOnServer(server -> {
            var player = player(server);
            var made = new BequestScene(player, CAVE);
            isTrue(made.place(), "山洞没放好");
            run(server, "time set noon");
            // 真客户端的朝向要随传送包发过去才算转身；看得见榻边，弟子就不会现身。
            var beside = Vec3.atBottomCenterOf(made.site.bedside().east());
            place(player, beside, beside.add(10, player.getEyeHeight(), 0));
            var actor = UUID.randomUUID().toString();
            long due = made.view().facts().ticks() + 1;
            made.store.change(player, view -> view.progress().toBuilder().setRoadside(view.progress().getRoadside()
                    .toBuilder().putMountainHistory(actor, RoadsideCase.newBuilder().setActor(actor)
                            .setKind(LastRequest.KIND).setSite(made.site.mouth().asLong())
                            .setDisciple(UUID.randomUUID().toString()).setEnding("accepted")
                            .setBequest(Bequest.newBuilder().setGate(made.bell.asLong()).setSerial(1).setDue(1)
                                    .setDelivered(true).setTributeAt(due)).build())).build());
            return made;
        });
        waitFor("弟子没来上香", server -> mourner(scene).isPresent());
        reel.actor = host.computeOnServer(server -> mourner(scene).orElseThrow().getUUID());
        host.runOnServer(server -> {
            var bed = Vec3.atBottomCenterOf(scene.site.elder());
            var side = Vec3.atBottomCenterOf(scene.site.bedside());
            var line = side.subtract(bed).multiply(1, 0, 1).normalize();
            var cross = new Vec3(-line.z, 0, line.x);
            // 人站在弟子斜后方，机位在另一侧，灵牌、香炉、弟子都看得见。
            place(player(server), side.add(line.scale(2)).add(cross.scale(-1)), bed.add(0, 1, 0));
            aim(side.add(line.scale(1.4)).add(cross.scale(1.9)).add(0, 1.9, 0), bed.add(line.scale(0.5)).add(0, 0.8, 0));
        });
        reel.roll(200);
        reel.check("香没插进炉里", server -> !CaveTribute.shown(server.overworld(), scene.site,
                CaveTribute.INCENSE_TAG).isEmpty());
        host.runOnServer(server -> {
            var bed = Vec3.atBottomCenterOf(scene.site.elder());
            var line = Vec3.atBottomCenterOf(scene.site.bedside()).subtract(bed).multiply(1, 0, 1).normalize();
            aim(bed.add(line.scale(1.9)).add(0, 1.4, 0), bed.add(0, 0.8, 0));
        });
        reel.roll(40);
    }

    // ---- 摆场 ----

    private void begin(SectRecord.Builder record) {
        host.runOnServer(server -> {
            StoryChat.wuxia.hall.house.dismiss(server);
            var player = player(server);
            player.setHealth(player.getMaxHealth());
            StoryChat.wuxia.sect.change(player, (old, now) -> Optional.of(record.setSect(SectRules.BAIWEI).build()));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            run(server, "meridian debug fatigue clear @a all");
            run(server, "meridian technique cooldown clear @a");
        });
        context.waitTicks(SETTLE);
    }

    private static void practise(MinecraftServer server, String form) {
        var outcome = YunxiForms.cast(player(server), form);
        isTrue(outcome.hasBinding(), "没起手 %s：%s", form, outcome);
    }

    /** 站到他东边这么远，面朝他。 */
    private void stand(double away) {
        host.runOnServer(server -> {
            var him = guan(server);
            place(player(server), him.position().add(away, 0, 0), him.getEyePosition());
        });
    }

    /** 馆里模板坐标的一处。 */
    private void put(Vec3 at, Vec3 look) {
        host.runOnServer(server -> place(player(server), Vec3.atLowerCornerOf(ORIGIN).add(at),
                Vec3.atLowerCornerOf(ORIGIN).add(look)));
    }

    private static void place(ServerPlayer player, Vec3 at, Vec3 look) {
        var line = look.subtract(at.add(0, player.getEyeHeight(), 0));
        player.teleportTo(player.level(), at.x, at.y, at.z, Set.of(),
                (float) Math.toDegrees(Math.atan2(-line.x, line.z)),
                (float) -Math.toDegrees(Math.atan2(line.y, line.horizontalDistance())), false /* resetCamera */);
    }

    private static void lens(Vec3 at, Vec3 target) {
        var origin = Vec3.atLowerCornerOf(ORIGIN);
        aim(origin.add(at), origin.add(target));
    }

    private static void aim(Vec3 at, Vec3 target) {
        var line = target.subtract(at);
        view = new View((float) Math.toDegrees(Math.atan2(-line.x, line.z)),
                (float) -Math.toDegrees(Math.atan2(line.y, line.horizontalDistance())), at.x, at.y, at.z);
    }

    private void film(String name, Script script, String... expected) {
        try {
            var reel = new Reel(name);
            try {
                script.run(reel);
                for (String clip : expected) {
                    if (!reel.seen.contains(clip)) {
                        problems.add(name + "：没播 " + clip + "，播了 " + reel.seen);
                    }
                }
            } catch (RuntimeException | AssertionError failed) {
                problems.add(name + "：" + failed.getMessage());
            }
            reel.finish();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private void waitFor(String failure, Predicate<MinecraftServer> done) {
        for (int tick = 0; tick < PATIENCE; tick++) {
            if (host.computeOnServer(done::test)) {
                return;
            }
            context.waitTick();
        }
        throw new IllegalStateException(failure);
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static Mob guan(MinecraftServer server) {
        return WuxiaHall.actor(server.overworld()).orElseThrow();
    }

    private static SectRecord record(MinecraftServer server) {
        return StoryChat.wuxia.sect.read(player(server)).orElseThrow().record();
    }

    private static Optional<Mob> mourner(BequestScene scene) {
        return scene.player.level().getEntitiesOfClass(Mob.class,
                new net.minecraft.world.phys.AABB(scene.site.bedside()).inflate(3),
                mob -> mob.entityTags().contains(CaveTribute.MOURNER_TAG)).stream().findFirst();
    }

    private static void run(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    /** 一段：每刻一帧，记两人此刻的剪辑。 */
    private final class Reel {
        private final Path directory;
        private final List<String> rows = new ArrayList<>();
        private final Set<String> seen = new LinkedHashSet<>();
        /** 画面里的另一个人；为空就是关泊声。 */
        private UUID actor;
        /** 跟着他走进讲堂。 */
        private boolean follow;

        Reel(String name) throws IOException {
            directory = Files.createDirectories(FRAMES.resolve(name));
            try (var stale = Files.list(directory)) {
                for (Path old : stale.toList()) {
                    Files.delete(old);
                }
            }
        }

        void server(Consumer<MinecraftServer> action) {
            host.runOnServer(action::accept);
        }

        void check(String failure, Predicate<MinecraftServer> good) {
            isTrue(host.computeOnServer(good::test), failure);
        }

        void roll(int ticks) {
            for (int tick = 0; tick < ticks; tick++) {
                frame();
            }
        }

        void until(String failure, Predicate<MinecraftServer> done) {
            for (int tick = 0; tick < PATIENCE; tick++) {
                if (host.computeOnServer(done::test)) {
                    return;
                }
                frame();
            }
            throw new IllegalStateException(failure);
        }

        private void frame() {
            context.waitTick();
            record State(long time, int id, Vec3 at) { }
            var state = host.computeOnServer(server -> {
                var other = actor == null ? WuxiaHall.actor(server.overworld()).<Entity>map(mob -> mob)
                        : Optional.ofNullable(server.overworld().getEntity(actor));
                return new State(server.overworld().getGameTime(), other.map(Entity::getId).orElse(-1),
                        other.map(Entity::position).orElse(null));
            });
            if (follow && state.at() != null) {
                var local = state.at().subtract(Vec3.atLowerCornerOf(ORIGIN));
                if (local.z < 17.5) {
                    // 讲堂里：从斜后方看着他走到西墙。
                    lens(new Vec3(36.2, 7.0, 15.2), new Vec3(Math.min(local.x, 36) - 0.3, 6.1, local.z));
                } else {
                    lens(local.add(3.2, 2.4, 4.6), local.add(0, 1.0, 0));
                }
            }
            int frame = rows.size();
            // 抽签得功法、选出身的界面到时候自己弹出来，挡住整个画面：见了就关。
            context.runOnClient(client -> {
                if (client.gui.screen() != null) {
                    client.gui.setScreen(null);
                }
            });
            String playing = context.computeOnClient(client -> sample(client, frame, state.id()));
            rows.add(frame + "\t" + state.time() + "\t" + playing);
        }

        private String sample(Minecraft client, int frame, int other) {
            ClientFrames.capture(client, directory.resolve(String.format(Locale.ROOT, "frame-%05d.png", frame)),
                    WIDTH, HEIGHT);
            return clips(PlayerAnimationClient.PLAYBACK.player(client.player.getUUID())) + "\t"
                    + (other < 0 ? "" : clips(PlayerAnimationClient.PLAYBACK.entity(other)));
        }

        private String clips(dev.kizuna.playeranimation.animation.AnimationPlayer playback) {
            var names = new ArrayList<String>();
            if (playback != null) {
                for (var clip : playback.active(PlayerPlayback.now(1))) {
                    // 村民骨架版带 _robed，对名字时不分。
                    seen.add(clip.entry().id().replaceFirst("_robed$", ""));
                    names.add(String.format(Locale.ROOT, "%s@%.3f", clip.entry().id(), clip.time()));
                }
            }
            return String.join(" ", names);
        }

        void finish() throws IOException {
            Files.writeString(directory.resolve("frames.tsv"), "frame\tworld_tick\tplayer\tother\n"
                    + String.join("\n", rows) + "\n");
        }
    }
}
