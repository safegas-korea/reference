package com.ymindustry.tcptest.component;

import java.nio.ByteBuffer;

public class Modbus {

    // Modbus-RTU CRC16 (polynomial 0xA001, init 0xFFFF, low-byte first)
    public static int crc16(byte[] data, int len) {
        int crc = 0xFFFF;
        for (int i = 0; i < len; i++) {
            crc ^= (data[i] & 0xFF);
            for (int b = 0; b < 8; b++) {
                if ((crc & 1) != 0) {
                    crc = (crc >>> 1) ^ 0xA001;
                } else {
                    crc = (crc >>> 1);
                }
            }
        }
        return crc & 0xFFFF;
    }

    public static boolean checkCrc(byte[] frame) {
        if (frame.length < 4) return false;
        int len = frame.length - 2;
        int crc = crc16(frame, len);
        int lo = frame[len] & 0xFF;
        int hi = frame[len + 1] & 0xFF;
        return lo == (crc & 0xFF) && hi == ((crc >> 8) & 0xFF);
    }

    /**
     * Read Holding Registers (0x03)
     * @param slave slave id (1~247)
     * @param startAddr 2-byte register address (예: 41001 -> 0xA029)
     * @param quantity 개수 (1~125)
     */
    public static byte[] buildReadHoldingRegisters(byte slave, int startAddr, int quantity) {
        ByteBuffer bb = ByteBuffer.allocate(8);
        bb.put(slave);          // Addr
        bb.put((byte)0x03);     // Func
        bb.put((byte)((startAddr >> 8) & 0xFF));
        bb.put((byte)(startAddr & 0xFF));
        bb.put((byte)((quantity >> 8) & 0xFF));
        bb.put((byte)(quantity & 0xFF));
        int crc = crc16(bb.array(), 6);
        bb.put((byte)(crc & 0xFF));        // CRC Low
        bb.put((byte)((crc >> 8) & 0xFF)); // CRC High
        return bb.array();
    }
}
