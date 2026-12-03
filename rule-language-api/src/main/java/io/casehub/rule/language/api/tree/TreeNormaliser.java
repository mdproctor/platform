package io.casehub.rule.language.api.tree;

/**
 * Rewrites a clause tree to its normal form so that equivalent trees compare as equal.
 * <p>
 * Five rules (spec §7):
 * <ol>
 *   <li>A state word used as a modifier and the same word used as a clause on the same thing are one form.</li>
 *   <li>A comparison is stored with the property on the left; a converse comparison is flipped.</li>
 *   <li>{@code is} / {@code equals} are one operator ({@link Op#EQ}), as are {@code is not} and "different" ({@link Op#NE}).</li>
 *   <li>A count of zero and {@link Quantity#NONE} are one form.</li>
 *   <li>For whole-number values only, {@code over n} ({@link Op#GT}) and {@code at least n+1} ({@link Op#GE}) are one form.</li>
 * </ol>
 */
public final class TreeNormaliser {

    private TreeNormaliser() {}

    /**
     * Normalise a clause to its canonical form.
     */
    public static Clause normalise(Clause clause) {
        return switch (clause) {
            case Clause.Compare c -> normaliseCompare(c);
            case Clause.Between b -> b;
            case Clause.State s -> s;
            case Clause.Exists e -> normaliseExists(e);
            case Clause.SameThing st -> st;
            case Clause.DateRelation d -> d;
            case Clause.Change ch -> ch;
            case Clause.Not n -> new Clause.Not(normalise(n.clause()));
            case Clause.NameType nt -> nt;
        };
    }

    private static Clause normaliseCompare(Clause.Compare c) {
        Value left = c.left();
        Op op = c.op();
        Value right = c.right();

        // Rule 2: property on the left. If right is a Prop and left is not, flip.
        if (!(left instanceof Value.Prop) && right instanceof Value.Prop) {
            var tmp = left;
            left = right;
            right = tmp;
            op = op.converse();
        }

        // Rule 5: for whole-number literals, GT n → GE n+1 (never for money or other types)
        if (op == Op.GT && right instanceof Value.Literal lit && isWholeNumber(lit.value())) {
            Object shifted = shiftUp(lit.value());
            right = new Value.Literal(shifted, String.valueOf(shifted), null);
            op = Op.GE;
        }
        if (op == Op.LT && left instanceof Value.Prop && right instanceof Value.Literal lit && isWholeNumber(lit.value())) {
            Object shifted = shiftDown(lit.value());
            right = new Value.Literal(shifted, String.valueOf(shifted), null);
            op = Op.LE;
        }

        return new Clause.Compare(left, op, right);
    }

    private static Clause normaliseExists(Clause.Exists e) {
        // Rule 4: count zero = NONE
        Quantity q = e.quantity();
        if (q instanceof Quantity.Exactly ex && ex.n() == 0) {
            q = Quantity.NONE;
        }
        if (q != e.quantity()) {
            return new Clause.Exists(e.owner(), e.relation(), e.filter(), e.window(), q);
        }
        return e;
    }

    private static boolean isWholeNumber(Object value) {
        return value instanceof Integer || value instanceof Long;
    }

    /** Increment preserving Integer vs Long type. */
    private static Object shiftUp(Object value) {
        if (value instanceof Integer i) return i + 1;
        return ((Long) value) + 1L;
    }

    /** Decrement preserving Integer vs Long type. */
    private static Object shiftDown(Object value) {
        if (value instanceof Integer i) return i - 1;
        return ((Long) value) - 1L;
    }
}
