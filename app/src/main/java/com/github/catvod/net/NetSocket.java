package com.github.catvod.net;

/** TVBox NetSocket 兼容占位：WebSocket 未实现，仅保证类与方法存在。 */
public class NetSocket {

    public boolean send(byte[] data) {
        return false;
    }

    public void cancel() {
    }

    public void close() {
    }

    public interface Listener {
    }

    public static class Event {
        public String type;
        public int code;
        public boolean binary;
        public Object content;
        public String error;
    }
}
