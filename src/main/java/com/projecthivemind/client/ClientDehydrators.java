package com.projecthivemind.client;

import java.util.List;

import com.projecthivemind.network.SyncDehydratorsPayload;

/** The hive's dehydrators as the server last told the client, for the Blocks tab. */
public final class ClientDehydrators {
    private static List<SyncDehydratorsPayload.Info> list = List.of();

    private ClientDehydrators() {
    }

    public static void update(List<SyncDehydratorsPayload.Info> infos) {
        list = List.copyOf(infos);
    }

    public static List<SyncDehydratorsPayload.Info> all() {
        return list;
    }
}
