package muninn.decoding;

import muninn.core.change.ChangeEvent;
import muninn.core.change.ChangeEvent.Delete;
import muninn.core.change.ChangeEvent.Insert;
import muninn.core.change.ChangeEvent.Update;
import muninn.core.change.OldImage;
import muninn.core.change.Row;
import muninn.core.schema.ColumnDef;
import muninn.core.schema.RelationSchema;
import muninn.core.value.ColumnValue;
import muninn.core.change.ChangeEvent.Truncate;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongFunction;

final class RowMessages {

    private RowMessages() {
    }

    private static final int TRUNCATE_CASCADE = 1;
    private static final int TRUNCATE_RESTART_IDENTITY = 2;

    static Truncate readTruncate(MessageReader reader, LongFunction<RelationSchema> relations) {
        int countOffset = reader.offset();
        int count = reader.readInt32();
        if (count <= 0) {
            throw new MalformedMessageException(countOffset, "Truncate com " + count + " relações");
        }

        int optionsOffset = reader.offset();
        byte options = reader.readByte();
        if ((options & ~(TRUNCATE_CASCADE | TRUNCATE_RESTART_IDENTITY)) != 0) {
            throw new MalformedMessageException(optionsOffset, "opções de Truncate desconhecidas: " + options);
        }

        if ((long) count * Integer.BYTES > reader.remaining()) {
            throw new MalformedMessageException(countOffset, "Truncate declara " + count
                    + " relações, mas só restam " + reader.remaining() + " bytes");
        }

        List<RelationSchema> truncated = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            truncated.add(relations.apply(reader.readUnsignedInt32()));
        }
        return new Truncate(truncated,
                (options & TRUNCATE_CASCADE) != 0,
                (options & TRUNCATE_RESTART_IDENTITY) != 0);
    }

    static Insert readInsert(MessageReader reader, LongFunction<RelationSchema> relations) {
        RelationSchema relation = relations.apply(reader.readUnsignedInt32());
        expectMarker(reader, 'N');
        return new Insert(readTuple(reader, relation));
    }

    static Update readUpdate(MessageReader reader, LongFunction<RelationSchema> relations) {
        RelationSchema relation = relations.apply(reader.readUnsignedInt32());

        OldImage oldImage = OldImage.NONE;
        int offset = reader.offset();
        char marker = reader.readType();
        if (marker == 'K' || marker == 'O') {
            Row oldRow = readTuple(reader, relation);
            oldImage = marker == 'K' ? new OldImage.Key(oldRow) : new OldImage.Full(oldRow);
            offset = reader.offset();
            marker = reader.readType();
        }
        if (marker != 'N') {
            throw new MalformedMessageException(offset,
                    "Update: esperado marcador 'N' (após 'K'/'O' opcional), recebido '" + marker + "'");
        }
        return new Update(oldImage, readTuple(reader, relation));
    }

    /** Int32 oid, Byte1('K'|'O'), TupleData. */
    static Delete readDelete(MessageReader reader, LongFunction<RelationSchema> relations) {
        RelationSchema relation = relations.apply(reader.readUnsignedInt32());

        int offset = reader.offset();
        char marker = reader.readType();
        return switch (marker) {
            case 'K' -> new Delete(new OldImage.Key(readTuple(reader, relation)));
            case 'O' -> new Delete(new OldImage.Full(readTuple(reader, relation)));
            default -> throw new MalformedMessageException(offset,
                    "Delete: esperado marcador 'K' ou 'O', recebido '" + marker + "'");
        };
    }

    /** Int16 nº de colunas e um valor por coluna, na ordem da Relation. */
    static Row readTuple(MessageReader reader, RelationSchema relation) {
        int offset = reader.offset();
        short count = reader.readInt16();
        int expected = relation.columns().size();
        if (count != expected) {
            throw new MalformedMessageException(offset, "TupleData com " + count + " colunas, mas "
                    + relation.qualifiedName() + " tem " + expected + " na última Relation");
        }
        List<ColumnValue> values = new ArrayList<>(expected);
        for (ColumnDef column : relation.columns()) {
            values.add(readValue(reader, column));
        }
        return new Row(relation, values);
    }

    private static ColumnValue readValue(MessageReader reader, ColumnDef column) {
        int offset = reader.offset();
        char kind = reader.readType();
        return switch (kind) {
            case 'n' -> ColumnValue.NULL;
            case 'u' -> ColumnValue.UNCHANGED_TOAST;
            case 't' -> ColumnValue.text(reader.readUtf8(reader.readInt32()), column.typeOid());
            case 'b' -> throw new MalformedMessageException(offset,
                    "valor binário na coluna " + column.name() + ": a opção binary não está habilitada");
            default -> throw new MalformedMessageException(offset,
                    "tipo de valor desconhecido '" + kind + "' na coluna " + column.name());
        };
    }

    private static void expectMarker(MessageReader reader, char expected) {
        int offset = reader.offset();
        char marker = reader.readType();
        if (marker != expected) {
            throw new MalformedMessageException(offset,
                    "esperado marcador '" + expected + "', recebido '" + marker + "'");
        }
    }
}