package muninn.core.change;

import muninn.core.lsn.Lsn;
import muninn.core.schema.RelationSchema;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Decoded domain event from pgoutput. Sealed hierarchy: a switch over
 * ChangeEvent is exhaustive, and a new event breaks compilation for those who don't handle it.

 * <p>
 * Line events don't have LSNs: in the protocol, the durable position is that of {@link Commit}.
 */
public sealed interface ChangeEvent {

    record Begin(Lsn finalLsn, Instant commitTime, long xid) implements ChangeEvent {
        public Begin {
            Objects.requireNonNull(finalLsn, "finalLsn");
            Objects.requireNonNull(commitTime, "commitTime");
            if (xid < 0 || xid > 0xFFFF_FFFFL) {
                throw new IllegalArgumentException("xid fora de 32 bits sem sinal: " + xid);
            }
        }
    }

    record Commit(Lsn commitLsn, Lsn endLsn, Instant commitTime) implements ChangeEvent {
        public Commit {
            Objects.requireNonNull(commitLsn, "commitLsn");
            Objects.requireNonNull(endLsn, "endLsn");
            Objects.requireNonNull(commitTime, "commitTime");
        }
    }

    sealed interface RowChange extends ChangeEvent {
        RelationSchema relation();
    }

    record Insert(Row newRow) implements RowChange {
        public Insert {
            Objects.requireNonNull(newRow, "newRow");
            if (newRow.hasUnchangedToast()) {
                throw new IllegalArgumentException("INSERT não pode ter TOAST não alterado");
            }
        }

        @Override
        public RelationSchema relation() {
            return newRow.relation();
        }
    }

    record Update(OldImage oldImage, Row newRow) implements RowChange {
        public Update {
            Objects.requireNonNull(oldImage, "oldImage");
            Objects.requireNonNull(newRow, "newRow");
            RelationSchema oldRelation = switch (oldImage) {
                case OldImage.None _ -> newRow.relation();
                case OldImage.Key key -> key.row().relation();
                case OldImage.Full full -> full.row().relation();
            };
            if (!oldRelation.equals(newRow.relation())) {
                throw new IllegalArgumentException("Imagens antiga e nova de relações diferentes");
            }
        }

        @Override
        public RelationSchema relation() {
            return newRow.relation();
        }
    }

    record Delete(OldImage oldImage) implements RowChange {
        public Delete {
            Objects.requireNonNull(oldImage, "oldImage");
            if (oldImage instanceof OldImage.None) {
                throw new IllegalArgumentException("DELETE sempre traz a chave ('K') ou a linha ('O')");
            }
        }

        @Override
        public RelationSchema relation() {
            return switch (oldImage) {
                case OldImage.Key key -> key.row().relation();
                case OldImage.Full full -> full.row().relation();
                case OldImage.None _ -> throw new AssertionError("validado no construtor");
            };
        }
    }

    record Truncate(List<RelationSchema> relations, boolean cascade, boolean restartIdentity)
            implements ChangeEvent {
        public Truncate {
            relations = List.copyOf(relations);
            if (relations.isEmpty()) {
                throw new IllegalArgumentException("TRUNCATE sem relações");
            }
        }
    }
}