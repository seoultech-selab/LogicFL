package logicfl.analyzer;

import java.util.ArrayList;
import java.util.List;

import com.sun.jdi.ArrayReference;
import com.sun.jdi.BooleanValue;
import com.sun.jdi.CharValue;
import com.sun.jdi.DoubleValue;
import com.sun.jdi.Field;
import com.sun.jdi.FloatValue;
import com.sun.jdi.ObjectReference;
import com.sun.jdi.PrimitiveValue;
import com.sun.jdi.StringReference;
import com.sun.jdi.Value;

import logicfl.logic.ValueFact;
import logicfl.logic.codefacts.Line;

/**
 * What {@link DynamicAnalyzer} keeps of a value read from the debugged JVM.
 * The value is copied when it is read, since it can change (or be collected) after the JVM resumes.
 * Values are only read from fields: no method is invoked in the debugged JVM.
 */
class ObservedValue {

    private boolean isNull;
    private Boolean bool;
    private Long integer;
    private Integer length;
    private String type;

    /**
     * @param value the value read from the debugged JVM, {@code null} for a null reference.
     * @param declaredType the name of the declared type of the variable holding the value.
     */
    static ObservedValue of(Value value, String declaredType) {
        ObservedValue v = new ObservedValue();
        if(value == null) {
            v.isNull = true;
        } else if(value instanceof PrimitiveValue p) {
            v.readPrimitive(p);
        } else if(value instanceof ObjectReference ref) {
            String typeName = ref.referenceType().name();
            //Lambda classes have generated names.
            if(!typeName.equals(declaredType) && !typeName.contains("$$Lambda"))
                v.type = typeName;
            if(isBox(typeName)) {
                if(readField(ref, "value") instanceof PrimitiveValue p)
                    v.readPrimitive(p);
            } else {
                v.length = lengthOf(ref);
            }
        }
        return v;
    }

    private void readPrimitive(PrimitiveValue p) {
        if(p instanceof BooleanValue b)
            bool = b.value();
        else if(p instanceof CharValue c)
            integer = (long)c.value();
        else if(!(p instanceof FloatValue) && !(p instanceof DoubleValue))
            integer = p.longValue();
    }

    private static boolean isBox(String typeName) {
        return switch(typeName) {
            case "java.lang.Boolean", "java.lang.Character", "java.lang.Byte", "java.lang.Short",
                "java.lang.Integer", "java.lang.Long" -> true;
            default -> false;
        };
    }

    /**
     * The length of an array or a string, or the size of a JDK object keeping it in a field
     * (StringBuilder, ArrayList, HashMap, ...), {@code null} for the others.
     */
    private static Integer lengthOf(ObjectReference ref) {
        if(ref instanceof StringReference s)
            return s.value().length();
        if(ref instanceof ArrayReference a)
            return a.length();
        for(String name : new String[]{"size", "count", "elementCount"}) {
            if(readField(ref, name) instanceof PrimitiveValue p && !(p instanceof BooleanValue))
                return p.intValue();
        }
        //HashSet keeps a map, TreeSet a navigable map, Arrays.asList() an array and unmodifiable views another collection.
        String typeName = ref.referenceType().name();
        String inner = typeName.startsWith("java.util.Collections$Unmodifiable") ? (typeName.endsWith("Map") ? "m" : "c")
            : switch(typeName) {
                case "java.util.HashSet", "java.util.LinkedHashSet" -> "map";
                case "java.util.TreeSet" -> "m";
                case "java.util.Arrays$ArrayList" -> "a";
                default -> null;
            };
        return inner != null && readField(ref, inner) instanceof ObjectReference o ? lengthOf(o) : null;
    }

    /** The value of an instance field declared by a JDK class. */
    private static Value readField(ObjectReference ref, String name) {
        Field field = ref.referenceType().fieldByName(name);
        if(field == null || field.isStatic() || !field.declaringType().name().startsWith("java."))
            return null;
        return ref.getValue(field);
    }

    List<ValueFact> toFacts(String expr, Line line) {
        List<ValueFact> facts = new ArrayList<>();
        if(isNull)
            facts.add(ValueFact.nullVal(expr, line));
        if(bool != null)
            facts.add(ValueFact.boolVal(expr, bool, line));
        if(integer != null)
            facts.add(ValueFact.intVal(expr, integer, line));
        if(length != null)
            facts.add(ValueFact.lengthVal(expr, length, line));
        if(type != null)
            facts.add(ValueFact.typeVal(expr, type, line));
        return facts;
    }

    @Override
    public String toString() {
        return "null=" + isNull + " bool=" + bool + " int=" + integer + " length=" + length + " type=" + type;
    }
}
