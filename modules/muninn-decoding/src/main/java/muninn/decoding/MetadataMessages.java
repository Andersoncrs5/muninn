package muninn.decoding;

import muninn.core.lsn.Lsn;

final class MetadataMessages {

    private MetadataMessages() {
    }

    record Origin(Lsn originCommitLsn, String name) {
    }

    record UserType(int oid, String namespace, String name) {
        String qualifiedName() {
            return namespace + "." + name;
        }
    }

    static Origin readOrigin(MessageReader reader) {
        Lsn originCommitLsn = reader.readLsn();
        String name = reader.readString();
        return new Origin(originCommitLsn, name);
    }

    static UserType readType(MessageReader reader) {
        int oid = reader.readInt32();
        String namespace = reader.readString();
        String name = reader.readString();
        return new UserType(oid, namespace, name);
    }
}