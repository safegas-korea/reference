package com.ymindustry.tcptest.component;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;


@Component
public class TcpServer {

    @Value("${app.tcp.listen-port}")
    private int listenPort;

    @Value("${app.tcp.so-timeout-ms}")
    private int soTimeoutMs;

    @Value("${app.tcp.rtu-inter-frame-delay-ms}")
    private int rtuInterFrameDelayMs;

    @Value("${app.data.request.interval}")
    private int dataRequestInterval;

    @Value("${app.data.request.startAddr}")
    private int startAddr;

    @Value("${app.data.request.endAddr}")
    private int endAddr;


    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    // 가스 타입 매핑 (문서 Gas type definition 표)
    private static final Map<Integer, String> GAS = Map.ofEntries(
            Map.entry(0, "None"),
            Map.entry(1, "CO"),
            Map.entry(2, "H2S"),
            Map.entry(3, "O2"),
            Map.entry(4, "EX"),
            Map.entry(5, "SO2"),
            Map.entry(6, "NH3"),
            Map.entry(7, "H2"),
            Map.entry(8, "N2"),
            Map.entry(9, "O3"),
            Map.entry(10, "TVOC"),
            Map.entry(11, "CL2"),
            Map.entry(12, "HCL"),
            Map.entry(13, "NO"),
            Map.entry(14, "NO2"),
            Map.entry(15, "PH3"),
            Map.entry(16, "AsH3"),
            Map.entry(17, "HCN"),
            Map.entry(18, "CO2"),
            Map.entry(19, "SF6"),
            Map.entry(20, "Br2"),
            Map.entry(21, "HBr"),
            Map.entry(22, "F2"),
            Map.entry(23, "HF"),
            Map.entry(24, "N2O"),
            Map.entry(25, "H2O2"),
            Map.entry(26, "NOX"),
            Map.entry(27, "SOX"),
            Map.entry(28, "Odor"),
            Map.entry(29, "VOC"),
            Map.entry(30, "CH4"),
            Map.entry(31, "C2H6"),
            Map.entry(32, "C3H8"),
            Map.entry(33, "C4H10"),
            Map.entry(34, "iC4H10"),
            Map.entry(35, "C5H12"),
            Map.entry(36, "C2H4"),
            Map.entry(37, "C3H6"),
            Map.entry(38, "C4H8"),
            Map.entry(39, "iC4H8"),
            Map.entry(40, "CH4O"),
            Map.entry(41, "C2H6O"),
            Map.entry(42, "C3H8O"),
            Map.entry(43, "iC3H8O"),
            Map.entry(44, "C4H10O"),
            Map.entry(45, "CH2O"),
            Map.entry(46, "C2H4O"),
            Map.entry(47, "C3H6O"),
            Map.entry(48, "C3H4O"),
            Map.entry(49, "C2H2"),
            // 중간 생략
            Map.entry(65, "LEL")
            // 후략

    );

    private static String unitName(int code) {
        switch (code) {
            case 0: return "PPM";
            case 1: return "PPB";
            case 2: return "%VOL";
            case 3: return "%LEL";
            case 4: return "mg/m3";
            case 5: return "°C";
            case 6: return "%RH";
            case 7: return "g/m3";
            case 8: return "ug/m3";
            case 9: return "Kpa";
            case 10: return "umol/mol";
            case 11: return "blank";
            case 12: return "(ou)";
            case 13: return "μg/m3";
            case 14: return "dB";
            case 15: return "Lux";
            case 16: return "mm";
            case 17: return "m/s";
            case 18: return "mW/cm2";
            case 19: return "nmol/mol";
            default: return "unknown(" + code + ")";
        }
    }

    private static String alarmText(int alarm) {
        return switch (alarm) {
            case 0 -> "invalid";
            case 1 -> "normal";
            case 2 -> "low alarm";
            case 3 -> "high alarm";
            case 4 -> "STEL alarm";
            case 5 -> "TWA alarm";
            case 6 -> "low battery";
            case 7 -> "anti-theft";
            case 8 -> "abnormal";
            default -> "unknown(" + alarm + ")";
        };
    }

    private static String gasName(int gasType) {
        return GAS.getOrDefault(gasType, "UNKNOWN(" + gasType + ")");
    }

    private static String formatByDecimals(long raw, int decimals) {
        BigDecimal bd = BigDecimal.valueOf(raw);
        if (decimals > 0) {
            bd = bd.movePointLeft(decimals);
            // 표시 소수점까지만, 나머지는 제거 → 버림
            bd = bd.setScale(decimals, RoundingMode.DOWN);
        }
        return bd.toPlainString();
    }

    @PostConstruct
    public void start() {
        Thread t = new Thread(this::run, "dr302-tcp-server");
        t.setDaemon(true);
        t.start();
    }

    private void run() {
        try (ServerSocket server = new ServerSocket(listenPort)) {
            System.out.println("[TCP] Listening on " + listenPort);
            while (true) {
                Socket sock = server.accept();
                System.out.println("[TCP] Connected from " + sock.getRemoteSocketAddress() + " @ " + LocalDateTime.now());
                handleClient(sock);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void handleClient(Socket sock) {
        try (sock) {
            sock.setSoTimeout(soTimeoutMs);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = new BufferedOutputStream(sock.getOutputStream());

            // start~end 주소 순차 요청 → N초 대기 → 반복
            while (true) {
                for (int addr = startAddr; addr <= endAddr; addr++) {

                    // 1) 장치 상태 블록 한번 읽어보기 (Slave ID=addr, Holding Registers 41001부터 17개)
                    byte[] req = Modbus.buildReadHoldingRegisters((byte) addr, 0xA029, 0x0011);
                    System.out.println("Request " + addr + " : " + Arrays.toString(req));
                    out.write(req);
                    out.flush();

                    // 2) 응답 수신 (최대 수십 바이트)
                    byte[] buf = readRtuFrame(in);
                    if (buf == null) {
                        System.err.println("[RX] No data / timeout (addr=" + addr + ")");
                        continue;
                    }

                    // Data check
                    String jsonString = new String(buf, StandardCharsets.UTF_8);
                    System.out.println(jsonString);

                    // 3) CRC 검증 & 파싱
                    if (!Modbus.checkCrc(buf)) {
                        System.err.println("[RX] CRC ERROR (addr=" + addr + "): " + HEX.formatHex(buf));
                        continue;
                    }

                    ModbusParsed p = parseStatusBlock(buf);
                    if (p != null) {
                        String gas = gasName(p.gasType);
                        String unit = unitName(p.unit);
                        String valueStr = formatByDecimals(p.valRaw, p.decimals);
                        String lowStr   = formatByDecimals(p.lowRaw, p.decimals);
                        String highStr  = formatByDecimals(p.highRaw, p.decimals);
                        String rangeStr = formatByDecimals(p.rangeRaw, p.decimals);
                        String alarmStr = alarmText(p.alarmStatus);

                        System.out.printf("[ADDR %d] gas=%s, unit=%s, decimals=%d, range=%s, value=%s, low=%s, high=%s, alarm=%s%n",
                                addr, gas, unit, p.decimals, rangeStr, valueStr, lowStr, highStr, alarmStr);
                    }

                    // RTU 프레임 간 최소 간격
                    try {
                        Thread.sleep(Math.max(1, rtuInterFrameDelayMs));
                    } catch (InterruptedException ignored) {

                    }
                }

                // 요청 후 N초 휴식
                try {
                    System.out.println("sleep..");
                    Thread.sleep(dataRequestInterval);
                } catch (InterruptedException ignored) {

                }
            }

        } catch (IOException e) {
            System.err.println("[TCP] Client error: " + e.getMessage());
        }
    }


    private byte[] readRtuFrame(InputStream in) throws IOException {
        // 1) 먼저 3바이트(Addr, Func, ByteCount/Exception)만 정확히 읽음
        byte[] hdr = readN(in, 3);
        if (hdr == null) return null;

        int func = hdr[1] & 0xFF;

        // 2) 예외 응답 (func | 0x80) = 0x83 등 → 총 5바이트(= 이미 3 + CRC2)
        if ( (func & 0x80) != 0 ) {
            byte[] tail = readN(in, 2); // CRC
            if (tail == null) return null;
            byte[] frame = new byte[5];
            System.arraycopy(hdr, 0, frame, 0, 3);
            System.arraycopy(tail, 0, frame, 3, 2);
            return frame;
        }

        // 3) 정상 응답 (0x03/0x04 등): 3바이트 이후 ByteCount 만큼 데이터 + CRC(2)
        int byteCount = hdr[2] & 0xFF;
        byte[] rest = readN(in, byteCount + 2); // data + CRC
        if (rest == null) return null;

        byte[] frame = new byte[3 + byteCount + 2];
        System.arraycopy(hdr, 0, frame, 0, 3);
        System.arraycopy(rest, 0, frame, 3, byteCount + 2);
        return frame;
    }

    // in에서 정확히 n 바이트를 읽을 때까지 블록 (소켓 SO_TIMEOUT 내에서 재시도)
    private byte[] readN(InputStream in, int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) return null;     // 연결 종료
            off += r;
        }
        return buf;
    }

    record ModbusParsed(int gasType, int unit, int decimals, long rangeRaw,
                        long valRaw, long lowRaw, long highRaw, int alarmStatus) {}

    private ModbusParsed parseStatusBlock(byte[] rx) {
        if (rx.length < 5) return null;
        int byteCount = rx[2] & 0xFF;
        if (rx.length < 3 + byteCount + 2) return null;
        byte[] data = new byte[byteCount];
        System.arraycopy(rx, 3, data, 0, byteCount);

        // 표의 정의에 따라 41001~ 순서대로 필드가 들어있습니다. (가스종류, 단위, 소수점, Range(4B), Value(4B), Low(4B), High(4B), STEL(4B), TWA(4B), Alarm(2B) …)
        // (세부 레지스터/코드 구조는 첨부 프로토콜 문서의 표를 그대로 따릅니다.)

        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);

        int gasType   = bb.getShort() & 0xFFFF;     // 41001
        int unit      = bb.getShort() & 0xFFFF;     // 41002
        int decimals  = bb.getShort() & 0xFFFF;     // 41003
        long rangeRaw = bb.getInt() & 0xFFFFFFFFL;  // 41004-41005
        long valRaw   = bb.getInt() & 0xFFFFFFFFL;  // 41006-41007
        long lowRaw   = bb.getInt() & 0xFFFFFFFFL;  // 41008-41009
        long highRaw  = bb.getInt() & 0xFFFFFFFFL;  // 41010-41011

        // STEL/TWA는 필요 시 동일 방식으로 읽기
        bb.getInt(); // STEL
        bb.getInt(); // TWA
        int alarmStatus = bb.getShort() & 0xFFFF;   // 41016

        return new ModbusParsed(gasType, unit, decimals, rangeRaw, valRaw, lowRaw, highRaw, alarmStatus);
    }
}