package com.projecthivemind.network;

import com.projecthivemind.ProjectHivemind;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Client to server: bring the camera to the construction at this spot (the Go button beside it on the Hive blocks page). */
public record GoToConstructionPayload(String dimension, BlockPos pos) implements CustomPacketPayload {
    public static final Type<GoToConstructionPayload> TYPE = new Type<>(ProjectHivemind.id("go_to_construction"));
    public static final StreamCodec<RegistryFriendlyByteBuf, GoToConstructionPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, GoToConstructionPayload::dimension,
            BlockPos.STREAM_CODEC, GoToConstructionPayload::pos,
            GoToConstructionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
