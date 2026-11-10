
package it.orionstudios.utils;

public class NormalizeText {

    private static final String NORMAL =
            "abcdefghijklmnopqrstuvwxyz";

    private static final String SMALL_CAPS =
            "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";

    public boolean isSmallCaps(String input) {
        if (input == null || input.isEmpty()) {
            return false;
        }

        int letters = 0;

        for (int i = 0; i < input.length();) {
            int cp = input.codePointAt(i);
            i += Character.charCount(cp);

            int idx = SMALL_CAPS.indexOf(cp);
            if (idx >= 0) {
                letters++;
                continue;
            }

            if (Character.isLetter(cp)) {
                return false;
            }
        }

        return letters > 0;
    }

    public String convertToSmallCaps(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }

        StringBuilder result = new StringBuilder();

        for (int i = 0; i < input.length();) {
            int cp = input.codePointAt(i);
            i += Character.charCount(cp);

            int lower = Character.toLowerCase(cp);
            int idx = NORMAL.indexOf(lower);

            if (idx >= 0) {
                result.append(SMALL_CAPS.charAt(idx));
            } else {
                result.appendCodePoint(cp);
            }
        }

        return result.toString();
    }

    public String normalizeSmallCaps(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }

        StringBuilder result = new StringBuilder();

        for (int i = 0; i < input.length();) {
            int cp = input.codePointAt(i);
            i += Character.charCount(cp);

            int idx = SMALL_CAPS.indexOf(cp);

            if (idx >= 0) {
                result.append(NORMAL.charAt(idx));
            } else {
                result.appendCodePoint(cp);
            }
        }

        return result.toString();
    }
}
