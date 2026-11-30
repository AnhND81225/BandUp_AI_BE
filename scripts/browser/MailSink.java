import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

// Test-only SMTP sink. No relay, disk persistence, credentials or external recipients.
class MailSink {
    static final List<String> messages = new CopyOnWriteArrayList<>();
    public static void main(String[] args) throws Exception {
        var http = HttpServer.create(new InetSocketAddress(8025), 0);
        http.createContext("/messages", exchange -> {
            byte[] body = ("[" + String.join(",", messages.stream().map(value -> "\"" + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)) + "\"").toList()) + "]").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        http.start();
        try (var server = new ServerSocket(1025)) {
            while (true) {
                var socket = server.accept();
                Thread.startVirtualThread(() -> receive(socket));
            }
        }
    }
    static void receive(Socket socket) {
        try (socket; var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            var output = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true)) {
            socket.setSoTimeout(30000);
            output.print("220 local-test-sink\r\n"); output.flush();
            boolean recipient = false;
            String line;
            while ((line = input.readLine()) != null) {
                String command = line.toUpperCase(Locale.ROOT);
                if (command.startsWith("QUIT")) { output.print("221 Bye\r\n"); output.flush(); break; }
                if (command.startsWith("RCPT TO:")) {
                    recipient = command.endsWith("@EXAMPLE.INVALID>");
                    output.print(recipient ? "250 OK\r\n" : "550 Test recipients only\r\n");
                } else if (command.equals("DATA") && recipient) {
                    output.print("354 End with dot\r\n"); output.flush();
                    var message = new StringBuilder();
                    while ((line = input.readLine()) != null && !line.equals(".")) {
                        if (message.length() > 100000) throw new IOException("Test message too large");
                        message.append(line.startsWith("..") ? line.substring(1) : line).append("\r\n");
                    }
                    messages.add(message.toString());
                    output.print("250 Stored\r\n");
                } else output.print("250 OK\r\n");
                output.flush();
            }
        } catch (IOException ignored) { /* Connection closed; no message content is logged. */ }
    }
}
