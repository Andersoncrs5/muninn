package muninn.decoding;

import muninn.core.change.ChangeEvent.Begin;
import muninn.core.change.ChangeEvent.Commit;
import muninn.core.lsn.Lsn;

import java.time.Instant;

final class TransactionMessages {

    private TransactionMessages() {
    }

    static Begin readBegin(MessageReader reader) {
        int offset = reader.offset();
        Lsn finalLsn = reader.readLsn();
        if (!finalLsn.isValid()) {
            throw new MalformedMessageException(offset, "final_lsn do Begin é 0/0");
        }
        Instant commitTime = reader.readTimestamp();
        long xid = reader.readUnsignedInt32();
        return new Begin(finalLsn, commitTime, xid);
    }

    static Commit readCommit(MessageReader reader) {
        int flagsOffset = reader.offset();
        byte flags = reader.readByte();
        if (flags != 0) {
            throw new MalformedMessageException(flagsOffset,
                    "flags do Commit devem ser 0 no protocolo v1, recebido " + flags);
        }
        Lsn commitLsn = reader.readLsn();
        int endOffset = reader.offset();
        Lsn endLsn = reader.readLsn();
        if (!endLsn.isAfter(commitLsn)) {
            throw new MalformedMessageException(endOffset,
                    "end_lsn " + endLsn + " não é posterior a commit_lsn " + commitLsn);
        }
        Instant commitTime = reader.readTimestamp();
        return new Commit(commitLsn, endLsn, commitTime);
    }
}