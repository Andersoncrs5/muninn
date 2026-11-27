package muninn.replication;

import muninn.core.lsn.Lsn;

import java.nio.ByteBuffer;

@FunctionalInterface
public interface RawMessageHandler {

    void onMessage(Lsn lsn, ByteBuffer payload) throws Exception;
}