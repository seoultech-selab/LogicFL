package sample;

import java.util.List;

/** The value returned by a generic method has another type than the caller expects. */
public class Sample8 {

    @SuppressWarnings("unchecked")
    static <T> T last(List<?> values, int count) {
        if(count > 1)
            return last(values.subList(1, values.size()), count - 1);
        return (T)values.get(0);
    }

    public static String join(List<?> values) {
        StringBuilder sb = new StringBuilder();
        for(int i = 1; i <= values.size(); i++) {
            String value = last(
                values, i);
            sb.append(value);
        }
        return sb.toString();
    }
}
