package com.example.phoneftp;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Small anonymous FTP server rooted at shared internal storage (path taken from the device). */
final class FtpServer {
    static final AtomicInteger clients = new AtomicInteger();
    private final int port;
    private volatile boolean running = false;
    private ServerSocket listener;
    private Thread thread;

    FtpServer(int port) { this.port = port; }
    synchronized void start() throws IOException {
        if (running) return;
        listener = new ServerSocket();
        listener.setReuseAddress(true);
        listener.bind(new InetSocketAddress("0.0.0.0", port));
        running = true;
        thread = new Thread(() -> {
            while (running) {
                try {
                    Socket client = listener.accept();
                    client.setSoTimeout(0);
                    Thread worker = new Thread(() -> { clients.incrementAndGet(); try { new Session(client).run(); } finally { clients.decrementAndGet(); } }, "ftp-client");
                    worker.start();
                } catch (IOException e) { if (running) e.printStackTrace(); }
            }
        }, "ftp-listener");
        thread.start();
    }
    synchronized void stop() {
        running = false;
        try { if (listener != null) listener.close(); } catch (IOException ignored) {}
        listener = null;
    }
    boolean isRunning() { return running; }

    private static final class Session {
        private final Socket control;
        private BufferedReader in;
        private BufferedWriter out;
        private ServerSocket passive;
        private Path cwd = Paths.get("");
        private Path renameFrom;
        private boolean loggedIn = false;
        private final Path root = android.os.Environment.getExternalStorageDirectory().toPath().toAbsolutePath().normalize();
        Session(Socket s) { control = s; }

        void run() {
            try (Socket ignored = control) {
                in = new BufferedReader(new InputStreamReader(control.getInputStream(), StandardCharsets.UTF_8));
                out = new BufferedWriter(new OutputStreamWriter(control.getOutputStream(), StandardCharsets.UTF_8));
                reply("220 Phone FTP ready - anonymous access");
                String line;
                while ((line = in.readLine()) != null) {
                    int sp = line.indexOf(' ');
                    String cmd = (sp < 0 ? line : line.substring(0, sp)).toUpperCase(Locale.ROOT);
                    String arg = sp < 0 ? "" : line.substring(sp + 1).trim();
                    if (!handle(cmd, arg)) break;
                }
            } catch (Exception ignored) {
            } finally { closePassive(); }
        }
        private boolean handle(String c, String a) throws IOException {
            switch (c) {
                case "USER": reply("331 Anonymous login accepted; send any password"); return true;
                case "PASS": loggedIn = true; reply("230 Login successful"); return true;
                case "QUIT": reply("221 Goodbye"); return false;
                case "SYST": reply("215 UNIX Type: L8"); return true;
                case "FEAT": reply("211-Features"); reply(" UTF8"); reply(" SIZE"); reply("211 End"); return true;
                case "OPTS": reply("200 OK"); return true;
                case "TYPE": reply("200 Type set"); return true;
                case "NOOP": reply("200 OK"); return true;
                case "PWD": reply("257 \"" + ftpPath(cwd) + "\" is current directory"); return true;
                case "CWD": {
                    Path p = resolve(a.isEmpty() ? "/" : a);
                    if (p != null && Files.isDirectory(p)) { cwd = root.relativize(p); reply("250 Directory changed"); }
                    else reply("550 Directory unavailable"); return true;
                }
                case "CDUP": { Path p = cwd.getParent(); cwd = p == null ? Paths.get("") : p; reply("200 Directory changed"); return true; }
                case "PASV": case "EPSV": openPassive(c.equals("EPSV")); return true;
                case "LIST": case "NLST": return listing(a, c.equals("NLST"));
                case "RETR": return retrieve(a);
                case "STOR": return store(a);
                case "DELE": { Path p = resolve(a); if (p != null && Files.isRegularFile(p)) { Files.delete(p); reply("250 File deleted"); } else reply("550 Cannot delete file"); return true; }
                case "MKD": { Path p = resolve(a); if (p != null) { Files.createDirectories(p); reply("257 Directory created"); } else reply("550 Invalid path"); return true; }
                case "RMD": { Path p = resolve(a); if (p != null && !p.equals(root) && Files.isDirectory(p)) { Files.delete(p); reply("250 Directory removed"); } else reply("550 Cannot remove directory"); return true; }
                case "SIZE": { Path p = resolve(a); if (p != null && Files.isRegularFile(p)) reply("213 " + Files.size(p)); else reply("550 Not a file"); return true; }
                case "RNFR": { renameFrom = resolve(a); if (renameFrom != null && Files.exists(renameFrom)) reply("350 Send RNTO"); else reply("550 Not found"); return true; }
                case "RNTO": { Path to = resolve(a); if (renameFrom != null && to != null) { Files.move(renameFrom, to, StandardCopyOption.REPLACE_EXISTING); reply("250 Renamed"); } else reply("550 Rename failed"); renameFrom = null; return true; }
                case "ABOR": closePassive(); reply("226 Abort successful"); return true;
                default: reply("502 Command not implemented"); return true;
            }
        }
        private boolean listing(String arg, boolean namesOnly) throws IOException {
            Path dir = arg.isEmpty() || arg.startsWith("-") ? resolve(".") : resolve(arg);
            if (dir == null || !Files.isDirectory(dir)) { reply("550 Not a directory"); return true; }
            Socket data = dataSocket(); if (data == null) return true;
            reply("150 Opening data connection");
            try (Socket ds = data; BufferedWriter w = new BufferedWriter(new OutputStreamWriter(ds.getOutputStream(), StandardCharsets.UTF_8))) {
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
                    for (Path p : stream) {
                        String name = p.getFileName().toString();
                        if (namesOnly) w.write(name + "\r\n");
                        else {
                            boolean d = Files.isDirectory(p);
                            String date = new SimpleDateFormat("MMM dd HH:mm", Locale.US).format(new Date(Files.getLastModifiedTime(p).toMillis()));
                            w.write((d ? "drwxr-xr-x" : "-rw-r--r--") + " 1 ftp ftp " + (d ? "0" : Files.size(p)) + " " + date + " " + name + "\r\n");
                        }
                    }
                }
                w.flush();
            } catch (Exception e) { reply("550 Listing failed"); return true; }
            reply("226 Transfer complete"); return true;
        }
        private boolean retrieve(String arg) throws IOException {
            Path p = resolve(arg);
            if (p == null || !Files.isRegularFile(p)) { reply("550 File unavailable"); return true; }
            Socket data = dataSocket(); if (data == null) return true;
            reply("150 Opening binary data connection");
            try (Socket ds = data; InputStream fis = Files.newInputStream(p); OutputStream os = ds.getOutputStream()) { copyStream(fis, os); os.flush(); }
            reply("226 Transfer complete"); return true;
        }
        private boolean store(String arg) throws IOException {
            Path p = resolve(arg);
            if (p == null || p.equals(root)) { reply("550 Invalid destination"); return true; }
            Path parent = p.getParent(); if (parent == null || !Files.isDirectory(parent)) { reply("550 Parent directory does not exist"); return true; }
            Socket data = dataSocket(); if (data == null) return true;
            reply("150 Ready to receive file");
            try (Socket ds = data; InputStream is = ds.getInputStream(); OutputStream os = Files.newOutputStream(p, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) { copyStream(is, os); }
            reply("226 Transfer complete"); return true;
        }
        private Path resolve(String value) {
            try {
                String v = value == null ? "" : value.trim();
                if (v.isEmpty()) v = ".";
                Path candidate = v.startsWith("/") ? root.resolve(v.substring(1)) : root.resolve(cwd).resolve(v);
                candidate = candidate.normalize().toAbsolutePath();
                if (!candidate.startsWith(root)) return null;
                return candidate;
            } catch (Exception e) { return null; }
        }
        private String ftpPath(Path rel) { String s = "/" + rel.toString().replace(File.separatorChar, '/'); return s.equals("/." ) ? "/" : s; }
        private void openPassive(boolean epsv) throws IOException {
            closePassive(); passive = new ServerSocket(); passive.setReuseAddress(true);
            passive.bind(new InetSocketAddress(0)); passive.setSoTimeout(15000);
            int p = passive.getLocalPort();
            if (epsv) reply("229 Entering Extended Passive Mode (|||" + p + "|)");
            else {
                String ip = control.getLocalAddress().getHostAddress();
                String[] q = ip.split("\\.");
                if (q.length != 4) { reply("522 Use EPSV"); closePassive(); return; }
                reply("227 Entering Passive Mode (" + String.join(",", q) + "," + (p / 256) + "," + (p % 256) + ")");
            }
        }
        private Socket dataSocket() throws IOException {
            if (passive == null) { reply("425 Use PASV first"); return null; }
            ServerSocket ps = passive; passive = null;
            try { return ps.accept(); }
            catch (SocketTimeoutException e) { reply("425 Data connection timed out"); return null; }
            finally { try { ps.close(); } catch (IOException ignored) {} }
        }
        private void closePassive() { if (passive != null) try { passive.close(); } catch (IOException ignored) {} passive = null; }
        private void reply(String s) throws IOException { out.write(s + "\r\n"); out.flush(); }
        private static void copyStream(InputStream in, OutputStream out) throws IOException { byte[] b = new byte[32768]; int n; while ((n = in.read(b)) != -1) out.write(b, 0, n); }
    }
}
