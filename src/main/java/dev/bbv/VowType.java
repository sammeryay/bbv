package dev.bbv;

/** The vows. Each one is a gem with one ability. */
public enum VowType {
    KIRBY("kirby", "Kirby Vow"),
    IVI("ivi", "IVI Vow");

    public final String id;
    public final String displayName;

    VowType(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    /** Config path of this vow's ability section, with a trailing dot. */
    public String base() {
        return id + ".";
    }

    public static VowType fromId(String id) {
        if (id == null) {
            return null;
        }
        for (VowType t : values()) {
            if (t.id.equalsIgnoreCase(id)) {
                return t;
            }
        }
        return null;
    }
}
