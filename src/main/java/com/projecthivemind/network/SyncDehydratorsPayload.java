package com.projecthivemind.network;

import java.util.List;

import com.projecthivemind.ProjectHivemind;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Server to client: the hive's dehydrators, for the Blocks tab (their state and which collector is assigned to each). */
public record SyncDehydratorsPayload(List<Info> dehydrators) implements CustomPacketPayload {
    public static final Type<SyncDehydratorsPayload> TYPE = new Type<>(ProjectHivemind.id("sync_dehydrators"));
    public static final int MAX_ENTRIES = 16;

    /** @param state 0 waiting for a worker to put it down, 1 down but with no collector, 2 working, 3 its collector is not there (yet) @param collectorId the entity id of the collector assigned, or -1 */
    public record Info(String dimension, BlockPos pos, int state, int collectorId) {
        public static final StreamCodec<RegistryFriendlyByteBuf, Info> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Info::dimension,
                BlockPos.STREAM_CODEC, Info::pos,
                ByteBufCodecs.VAR_INT, Info::state,
                ByteBufCodecs.VAR_INT, Info::collectorId,
                Info::new);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, SyncDehydratorsPayload> STREAM_CODEC = StreamCodec.composite(
            Info.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_ENTRIES)), SyncDehydratorsPayload::dehydrators,
            SyncDehydratorsPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
