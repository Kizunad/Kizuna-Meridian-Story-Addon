package dev.kizuna.meridian.story.fabric.client;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import dev.kizuna.meridian.story.fabric.RivalSwordsman;
import dev.kizuna.meridian.story.fabric.StorySkins;
import dev.kizuna.playeranimation.api.PlayerAnimationHost;
import dev.kizuna.playeranimation.protocol.pb.EntityAnimationProtocol.BindGeometry;
import dev.kizuna.playeranimation.protocol.pb.EntityAnimationProtocol.EntityAnimationRequest;
import dev.kizuna.playeranimation.protocol.pb.EntityAnimationProtocol.EntityAnimationResponse;
import dev.kizuna.playeranimation.protocol.pb.EntityAnimationProtocol.RegisterGeometry;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.ModelLayerRegistry;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;

/**
 * 客户端入口：陈恪用玩家模型和专画皮肤，PA 骨架借玩家的 24 骨几何，守架与剑式动作因此照常播放。
 * 记了专属皮肤的剧情人物（{@link StorySkins}）同样换成人形模型，并逐个实体绑到这份玩家几何上。
 */
public final class StoryClient implements ClientModInitializer {
    static final ModelLayerLocation RIVAL_LAYER = new ModelLayerLocation(RivalSwordsman.ID, "main");
    private static final Identifier GEOMETRY_LISTENER =
            Identifier.fromNamespaceAndPath("meridian_story", "rival_geometry");
    private static final Identifier PLAYER_GEOMETRY =
            Identifier.fromNamespaceAndPath("kizuna_players_animation", "geo/player_skeleton.geo.json");
    private static final String CLASSIC = "geometry.player.classic";
    /** 已经绑到玩家几何的剧情人物（客户端实体 ID）。几何重载后清空，下一刻重新绑到新的那份。 */
    private static final Set<Integer> BOUND = new HashSet<>();

    @Override
    public void onInitializeClient() {
        // 渲染器登记到原版表；几何在每次资源重载后重新交给 PA，与 PA 自己的玩家骨架同源。
        ModelLayerRegistry.registerModelLayer(RIVAL_LAYER, RivalRenderer::layer);
        ModelLayerRegistry.registerModelLayer(SkinnedActorRenderer.LAYER, SkinnedActorRenderer::layer);
        EntityRenderers.register(RivalSwordsman.type(), RivalRenderer::new);
        var host = host();
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(GEOMETRY_LISTENER,
                (ResourceManagerReloadListener) manager -> registerGeometry(host, manager));
        ClientTickEvents.END_CLIENT_TICK.register(client -> bindSkinned(host, client));
        StoryGoals.initialize();
        StoryBearings.initialize();
    }

    private static PlayerAnimationHost host() {
        List<PlayerAnimationHost> hosts = FabricLoader.getInstance()
                .getEntrypoints(PlayerAnimationHost.ENTRYPOINT, PlayerAnimationHost.class);
        if (hosts.size() != 1) {
            throw new IllegalStateException("必须发现唯一的 PA 字节入口，实际数量: " + hosts.size());
        }
        return hosts.getFirst();
    }

    private static void bindSkinned(PlayerAnimationHost host, Minecraft client) {
        // 每刻核一遍：新载入的、刚同步到皮肤的绑上；卸载了的或皮肤撤掉的解绑，免得实体 ID 复用时错绑。
        if (client.level == null) {
            BOUND.clear();
            return;
        }
        Set<Integer> seen = new HashSet<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity instanceof Mob mob && mob.hasAttached(StorySkins.SKIN)) {
                seen.add(entity.getId());
                if (!BOUND.contains(entity.getId()) && bind(host, entity.getId(), CLASSIC)) {
                    BOUND.add(entity.getId());
                }
            }
        }
        for (var iterator = BOUND.iterator(); iterator.hasNext();) {
            int id = iterator.next();
            if (!seen.contains(id)) {
                bind(host, id, "");
                iterator.remove();
            }
        }
    }

    private static boolean bind(PlayerAnimationHost host, int entityId, String geometryId) {
        // 几何还没注册（资源尚未重载完）时 PA 会拒绝，下一刻再试。
        var request = EntityAnimationRequest.newBuilder()
                .setRequestId("bind:" + entityId)
                .setBindGeometry(BindGeometry.newBuilder().setEntityId(entityId).setGeometryId(geometryId))
                .build();
        try {
            var response = EntityAnimationResponse.parseFrom(host.exchange(request.toByteArray()));
            return response.getCode() == EntityAnimationResponse.Code.OK;
        } catch (InvalidProtocolBufferException failure) {
            throw new IllegalStateException("PA 返回了无法解码的绑定回执", failure);
        }
    }

    private static void registerGeometry(PlayerAnimationHost host, ResourceManager manager) {
        BOUND.clear();
        // 玩家骨架是 PA 包内固定资源，读不到或被拒都是装配错误。
        byte[] geometry;
        try (var stream = manager.getResourceOrThrow(PLAYER_GEOMETRY).open()) {
            geometry = stream.readAllBytes();
        } catch (IOException failure) {
            throw new IllegalStateException("无法读取玩家骨架 " + PLAYER_GEOMETRY, failure);
        }
        var registration = RegisterGeometry.newBuilder()
                .setGeometryId(CLASSIC)
                .setGeometryJson(ByteString.copyFrom(geometry))
                .addEntityTypes(RivalSwordsman.ID.toString())
                .build();
        var request = EntityAnimationRequest.newBuilder()
                .setRequestId("register:" + RivalSwordsman.ID)
                .setRegisterGeometry(registration)
                .build();
        EntityAnimationResponse response;
        try {
            response = EntityAnimationResponse.parseFrom(host.exchange(request.toByteArray()));
        } catch (InvalidProtocolBufferException failure) {
            throw new IllegalStateException("PA 返回了无法解码的几何回执", failure);
        }
        if (response.getCode() != EntityAnimationResponse.Code.OK) {
            throw new IllegalStateException("PA 拒绝陈恪的几何：" + response.getDetail());
        }
    }
}
