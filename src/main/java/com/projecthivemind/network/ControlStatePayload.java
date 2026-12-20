package com.projecthivemind.network;

import com.projecthivemind.ProjectHivemind;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Server to client: the scout whose body the player is playing now (its entity id), or -1 when the player is not playing one. */
public record ControlStatePayload(int scoutId) implements CustomPacketPayload {
    public static final Type<ControlStatePayload> TYPE = new Type<>(ProjectHivemind.id("control_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ControlStatePayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ControlStatePayload::scoutId,
            ControlStatePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
