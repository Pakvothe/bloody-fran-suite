package ar.fran.bloody.phone;

import android.content.Context;
import android.database.Cursor;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.telephony.PhoneNumberUtils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The contacts that have a number, read once while a screen needs them. A copy to show, never to write back. */
final class Book {
    static final class Number {
        String number, label, key;
        boolean main;
    }

    static final class Person {
        long id;
        String key, name, thumbnail, folded;
        boolean starred;
        final List<Number> numbers = new ArrayList<>(1);

        /** The number to call without asking, or null if there is a choice to make. */
        String only() {
            if (numbers.size() == 1) return numbers.get(0).number;
            for (Number n : numbers) if (n.main) return n.number;
            return null;
        }
    }

    final List<Person> people = new ArrayList<>();
    /** One line per number for the keypad search, and whose line each one is. */
    String lines;
    final List<Person> linePerson = new ArrayList<>();
    final List<Number> lineNumber = new ArrayList<>();

    /** Null without access. Every account, as the provider gives it. */
    static Book load(Context c) {
        String[] columns = {Phone.CONTACT_ID, Phone.LOOKUP_KEY, Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER, Phone.TYPE,
                Phone.LABEL, Phone.IS_SUPER_PRIMARY, Phone.STARRED, Phone.PHOTO_THUMBNAIL_URI, Phone.NORMALIZED_NUMBER};
        try (Cursor r = c.getContentResolver().query(Phone.CONTENT_URI, columns, null, null, Phone.SORT_KEY_PRIMARY)) {
            if (r == null) return null;
            Book b = new Book();
            Map<Long, Person> byId = new LinkedHashMap<>();
            while (r.moveToNext()) {
                String number = r.getString(3);
                if (number == null || number.trim().isEmpty()) continue;
                long id = r.getLong(0);
                Person p = byId.get(id);
                if (p == null) {
                    p = new Person();
                    p.id = id;
                    p.key = r.getString(1);
                    p.name = r.getString(2);
                    if (p.name == null || p.name.trim().isEmpty()) p.name = number;
                    p.starred = r.getInt(7) != 0;
                    p.thumbnail = r.getString(8);
                    byId.put(id, p);
                }
                String same = r.getString(9);
                if (same == null) same = PhoneNumberUtils.stripSeparators(number);
                boolean repeated = false;
                // Two accounts often keep the same number twice.
                for (Number n : p.numbers) {
                    if (n.key.equals(same)) {
                        n.main |= r.getInt(6) != 0;
                        repeated = true;
                    }
                }
                if (repeated) continue;
                Number n = new Number();
                n.number = number;
                n.key = same;
                n.label = Numbers.label(c, r.getInt(4), r.getString(5));
                n.main = r.getInt(6) != 0;
                p.numbers.add(n);
            }
            StringBuilder lines = new StringBuilder();
            for (Person p : byId.values()) {
                b.people.add(p);
                for (Number n : p.numbers) {
                    lines.append('\n').append(p.id).append('\t').append(p.starred ? '1' : '0').append('\t')
                            .append(Core.line(p.name)).append('\t').append(Core.line(n.number));
                    b.linePerson.add(p);
                    b.lineNumber.add(n);
                }
            }
            b.lines = lines.toString();
            return b;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Lower case without accents, for the search field. */
    static String fold(String s) {
        String d = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(d.length());
        for (int i = 0; i < d.length(); i++) {
            char x = d.charAt(i);
            if (Character.getType(x) != Character.NON_SPACING_MARK) out.append(Character.toLowerCase(x));
        }
        return out.toString();
    }

    List<Person> find(String query) {
        String q = fold(query.trim());
        if (q.isEmpty()) return people;
        String digits = PhoneNumberUtils.stripSeparators(q);
        boolean number = !digits.isEmpty() && q.matches("[0-9+() .\\-]+");
        List<Person> found = new ArrayList<>();
        for (Person p : people) {
            if (p.folded == null) p.folded = fold(p.name);
            boolean hit = p.folded.contains(q);
            for (int i = 0; !hit && number && i < p.numbers.size(); i++) {
                hit = PhoneNumberUtils.stripSeparators(p.numbers.get(i).number).contains(digits);
            }
            if (hit) found.add(p);
        }
        return found;
    }
}
