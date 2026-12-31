package ru.meatparasite;

import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public final class Net {
    /** Клиентская копия состояний игроков: id сущности -> флаги. */
    public static final Map<Integer, Integer> CLIENT_FLAGS = new HashMap<>();

    /** Клиент: id игрока -> данные тела, в которое он вселился. */
    public static final Map<Integer, CompoundTag> CLIENT_MORPHS = new HashMap<>();
    /** Задаётся на клиенте. */
    public static Consumer<Fx> FX_HANDLER = fx -> { };

    /** Клиент: запас паразита 0..100. */
    public static float clientMass = 100;

    public record Mass(float value) implements CustomPacketPayload {
        public static final Type<Mass> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MeatParasite.ID, "mass"));
        public static final StreamCodec<ByteBuf, Mass> CODEC =
                StreamCodec.composite(ByteBufCodecs.FLOAT, Mass::value, Mass::new);

        @Override
        public Type<Mass> type() {
            return TYPE;
        }
    }

    public record Morph(int entityId, CompoundTag data) implements CustomPacketPayload {
        public static final Type<Morph> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MeatParasite.ID, "morph"));
        public static final StreamCodec<ByteBuf, Morph> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Morph::entityId, ByteBufCodecs.COMPOUND_TAG, Morph::data, Morph::new);

        @Override
        public Type<Morph> type() {
            return TYPE;
        }
    }

    public record Fx(int owner, int kind, int target, double x, double y, double z, float progress)
            implements CustomPacketPayload {
        public static final int END = 0, CRAWL = 1, FLOW = 2, GRAB = 3, HARVEST = 4;
        public static final Type<Fx> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MeatParasite.ID, "fx"));
        public static final StreamCodec<ByteBuf, Fx> CODEC = StreamCodec.of(
                (buf, f) -> {
                    buf.writeInt(f.owner).writeInt(f.kind).writeInt(f.target);
                    buf.writeDouble(f.x).writeDouble(f.y).writeDouble(f.z).writeFloat(f.progress);
                },
                buf -> new Fx(buf.readInt(), buf.readInt(), buf.readInt(),
                        buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readFloat()));

        @Override
        public Type<Fx> type() {
            return TYPE;
        }
    }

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
