package muninn.decoding;

import muninn.core.schema.ColumnDef;
import muninn.core.schema.RelationSchema;
import muninn.core.schema.ReplicaIdentity;

import java.util.ArrayList;
import java.util.List;


final class RelationMessages {

    private static final int KEY_FLAG = 1;

    private RelationMessages() {
    }

    static RelationSchema readRelation(MessageReader reader) {
        long relationId = reader.readUnsignedInt32();
        String namespace = reader.readString();
        String name = reader.readString();
        ReplicaIdentity identity = readReplicaIdentity(reader);
        int count = readColumnCount(reader);

        List<ColumnDef> columns = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            columns.add(readColumn(reader));
        }
        return new RelationSchema(relationId, namespace, name, identity, columns);
    }

    private static ReplicaIdentity readReplicaIdentity(MessageReader reader) {
        int offset = reader.offset();
        char code = reader.readType();
        try {
            return ReplicaIdentity.fromCode(code);
        } catch (IllegalArgumentException e) {
            throw new MalformedMessageException(offset, "replica identity desconhecida: '" + code + "'", e);
        }
    }

    private static int readColumnCount(MessageReader reader) {
        int offset = reader.offset();
        short count = reader.readInt16();
        if (count < 0) {
            throw new MalformedMessageException(offset, "número de colunas negativo: " + count);
        }
        return count;
    }

    private static ColumnDef readColumn(MessageReader reader) {
        int offset = reader.offset();
        byte flags = reader.readByte();
        if ((flags & ~KEY_FLAG) != 0) {
            throw new MalformedMessageException(offset, "flags de coluna desconhecidas: " + flags);
        }
        String name = reader.readString();
        int typeOid = reader.readInt32();
        int typeModifier = reader.readInt32();
        return new ColumnDef(name, typeOid, typeModifier, (flags & KEY_FLAG) != 0);
    }
}