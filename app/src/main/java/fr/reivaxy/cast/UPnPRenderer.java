package fr.reivaxy.cast;

public class UPnPRenderer {
    public final String friendlyName;
    public final String controlUrl;

    public UPnPRenderer(String friendlyName, String controlUrl) {
        this.friendlyName = friendlyName;
        this.controlUrl = controlUrl;
    }

    @Override
    public String toString() {
        return friendlyName;
    }
}
