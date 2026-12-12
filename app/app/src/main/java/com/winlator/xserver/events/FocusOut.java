package com.winlator.xserver.events;

import com.winlator.xconnector.XOutputStream;
import com.winlator.xconnector.XStreamLock;
import com.winlator.xserver.Window;

import java.io.IOException;

public class FocusOut extends Event {
    public static final byte NOTIFY_NONLINEAR = 3;
    public static final byte NOTIFY_NORMAL = 0;

    private final Window window;

    public FocusOut(Window window) {
        super(10);
        this.window = window;
    }

    @Override
    public void send(short sequenceNumber, XOutputStream outputStream) throws IOException {
        try (XStreamLock lock = outputStream.lock()) {
            outputStream.writeByte(code);
            outputStream.writeByte(NOTIFY_NONLINEAR);
            outputStream.writeShort(sequenceNumber);
            outputStream.writeInt(window.id);
            outputStream.writeByte(NOTIFY_NORMAL);
            outputStream.writePad(23);
        }
    }
}
