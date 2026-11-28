package fr.tangoman.freeremote;

import java.util.Collections;
import java.util.List;

final class Device {

    enum Type {
        ANDROID_TV,
        FREEBOX,
        FREEBOX_HID
    }

    final Type type;
    final String name;
    final String host;
    final int port;
    final List<FreeboxClient.Channel> channels;

    private Device(Type type, String name, String host, int port,
                   List<FreeboxClient.Channel> channels) {
        this.type = type;
        this.name = name;
        this.host = host;
        this.port = port;
        this.channels = channels == null ? Collections.emptyList() : channels;
    }

    static Device androidTv(String name, String host, int port) {
        return new Device(Type.ANDROID_TV, name, host, port, null);
    }

    static Device freebox(String host, List<FreeboxClient.Channel> channels) {
        return new Device(Type.FREEBOX, "Freebox (" + host + ")", host, 80, channels);
    }

    static Device freeboxHid(String name, String host, int port) {
        return new Device(Type.FREEBOX_HID, name, host, port, null);
    }

    @Override
    public String toString() {
        if (type == Type.ANDROID_TV) {
            return name + "  —  Android TV  —  " + host + ":" + port;
        }
        if (type == Type.FREEBOX_HID) {
            return name + "  —  Freebox Player  —  " + host + ":" + port;
        }
        return name + "  —  " + channels.size() + " channels";
    }
}
