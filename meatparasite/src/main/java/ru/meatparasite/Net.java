package ru.meatparasite;

import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public final class Net {
    /** Клиентская копия состояний игроков: id сущности -> флаги. */
    public static final Map<Integer, Integer> CLIENT_FLAGS = new HashMap<>();

    public record Action(int ability) implements CustomPacketPayload {
        public static final Type<Action> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MeatParasite.ID, "action"));
        public static final StreamCodec<ByteBuf, Action> CODEC =
                StreamCodec.composite(ByteBufCodecs.VAR_INT, Action::ability, Action::new);

        @Override
        public Type<Action> type() {
            return TYPE;
        }
    }

    public record Sync(int entityId, int flags) implements CustomPacketPayload {
        public static final Type<Sync> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MeatParasite.ID, "sync"));
        public static final StreamCodec<ByteBuf, Sync> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Sync::entityId, ByteBufCodecs.VAR_INT, Sync::flags, Sync::new);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }
}
