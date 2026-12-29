package ar.fran.bloody.phone;

/** What a dialed string is. Plain Java, tested on the PC: placing a call never depends on the Blood core. */
final class Rules {
    private Rules() {}

    /** The code of {@code *#*#code#*#*}, or null. */
    static String secretCode(String n) {
        if (n.length() <= 8 || !n.startsWith("*#*#") || !n.endsWith("#*#*")) return null;
        String code = n.substring(4, n.length() - 4);
        for (int i = 0; i < code.length(); i++) if (code.charAt(i) < '0' || code.charAt(i) > '9') return null;
        return code;
    }

    /** A code for the network or the phone (MMI, USSD): another app cannot make us send one without the user. */
    static boolean isCode(String n) {
        String t = n.trim();
        return t.startsWith("*") || t.startsWith("#");
    }
}
