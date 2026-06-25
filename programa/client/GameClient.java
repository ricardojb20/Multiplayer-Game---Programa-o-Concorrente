import processing.core.PApplet;
import processing.core.PFont;
import java.io.*;
import java.util.ArrayList;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.net.*;

public class GameClient extends PApplet {

    // CONSTANTES
    static final String SERVER_HOST = "localhost";
    static final int SERVER_PORT = 5550;
    static final int WIN_WIDTH = 800;
    static final int WIN_HEIGHT = 600;

    // ESTADO DA APLICAÇÃO
    enum Screen { LOGIN, LOBBY, GAME, GAME_OVER }

    // Shared state — protected by lock
    Screen currentScreen = Screen.LOGIN;
    String lastResponse = "";
    String errorMessage = "";
    String topList = "";
    boolean waitingForGame = false;
    boolean gamePending = false;
    boolean gameCreatedWaiting = false;
    int gamePlayers = 0;
    long timerStart = 0;
    int timerDuration = 0;
    long gameStartTime = 0;
    String gameOverScores = "";
    long lastTopRequest = 0;

    Lock lock = new ReentrantLock();

    // Rede
    NetworkThread network;

    String usernameField = "";
    String passwordField = "";
    boolean typingUsername = true;

    // MODELOS DE DADOS DO JOGO

    class Player {
        String username;
        float x, y, angle, mass;
        int score;

        Player(String username, float x, float y, float angle, float mass, int score) {
            this.username = username;
            this.x = x;
            this.y = y;
            this.angle = angle;
            this.mass = mass;
            this.score = score;
        }

        // Computes the display radius from mass using r = sqrt(mass / π).
        // Input:  (none — uses this.mass)
        // Output: radius in pixels
        float radius() {
            return (float) Math.sqrt(mass / Math.PI);
        }
    }

    class ObjectData {
        int id;
        String type; // "edible" or "poison"
        float x, y, radius;

        ObjectData(int id, String type, float x, float y, float radius) {
            this.id = id;
            this.type = type;
            this.x = x;
            this.y = y;
            this.radius = radius;
        }
    }

    ArrayList<Player> players = new ArrayList<>();
    ArrayList<ObjectData> objects = new ArrayList<>();

    // PROCESSING — SETUP & DRAW

    
    public void settings() {
        size(WIN_WIDTH, WIN_HEIGHT);
    }

    public void setup() {
        surface.setTitle("PC Game");
        textSize(16);
        network = new NetworkThread(SERVER_HOST, SERVER_PORT);
        network.start();
    }

    public void draw() {
        background(240);

        lock.lock();
        try {
            if (currentScreen == Screen.LOBBY) {
                long now = System.currentTimeMillis();
                if (now - lastTopRequest > 5000) {
                    lastTopRequest = now;
                    network.send("TOP");
                }
            }
            switch (currentScreen) {
                case LOGIN:     drawLogin();    break;
                case LOBBY:     drawLobby();    break;
                case GAME:      drawGame();     break;
                case GAME_OVER: drawGameOver(); break;
            }
        } finally {
            lock.unlock();
        }
    }

    // ECRÃ DE LOGIN

    void drawLogin() {
        fill(30);
        textSize(32);
        textAlign(CENTER);
        text("PC Game — Mini-Jogo 2D", WIN_WIDTH / 2, 80);

        textSize(16);
        textAlign(LEFT);

        fill(typingUsername ? color(200, 220, 255) : 255);
        stroke(typingUsername ? color(50, 100, 200) : 180);
        strokeWeight(2);
        rect(300, 180, 300, 40, 5);
        fill(30);
        noStroke();
        text("Username:", 300, 170);
        text(usernameField + (typingUsername ? "|" : ""), 310, 207);

        fill(!typingUsername ? color(200, 220, 255) : 255);
        stroke(!typingUsername ? color(50, 100, 200) : 180);
        strokeWeight(2);
        rect(300, 260, 300, 40, 5);
        fill(30);
        noStroke();
        text("Password:", 300, 250);
        String masked = "";
        for (int i = 0; i < passwordField.length(); i++) masked += "*";
        text(masked + (!typingUsername ? "|" : ""), 310, 287);

        if (isMouseOver(300, 340, 140, 45)) fill(50, 130, 200); else fill(70, 150, 220);
        noStroke();
        rect(300, 340, 140, 45, 5);
        fill(255);
        textAlign(CENTER);
        text("Registar", 370, 369);

        if (isMouseOver(460, 340, 140, 45)) fill(50, 170, 80); else fill(70, 190, 100);
        rect(460, 340, 140, 45, 5);
        fill(255);
        text("Login", 530, 369);

        textAlign(CENTER);
        if (errorMessage.length() > 0) {
            fill(200, 30, 30);
            textSize(14);
            text(errorMessage, WIN_WIDTH / 2, 420);
        }
        if (lastResponse.length() > 0) {
            fill(30, 150, 30);
            textSize(14);
            text(lastResponse, WIN_WIDTH / 2, 450);
        }

        fill(120);
        textSize(12);
        text("TAB para alternar campos  |  ENTER para login", WIN_WIDTH / 2, 500);
    }

    // ECRÃ DE LOBBY

    void drawLobby() {
        int cx = WIN_WIDTH / 2;
        int bx = cx - 100; 

        fill(30);
        textSize(28);
        textAlign(CENTER);
        text("Lobby", cx, 55);

        textSize(15);
        fill(60);
        text("Bem-vindo! Estás autenticado.", cx, 90);

        if (waitingForGame || gamePending) {
            fill(150);
            noStroke();
            rect(bx, 115, 200, 45, 5);
            fill(255);
            textAlign(CENTER);
            textSize(15);
            text("A aguardar...", cx, 143);
        } else {
            if (isMouseOver(bx, 115, 200, 45)) fill(50, 130, 200); else fill(70, 150, 220);
            noStroke();
            rect(bx, 115, 200, 45, 5);
            fill(255);
            textAlign(CENTER);
            textSize(15);
            text("Jogar", cx, 143);
        }

        if (isMouseOver(bx, 172, 200, 45)) fill(180, 50, 50); else fill(200, 70, 70);
        noStroke();
        rect(bx, 172, 200, 45, 5);
        fill(255);
        textAlign(CENTER);
        textSize(15);
        text("Logout", cx, 200);

        fill(30);
        textSize(18);
        textAlign(CENTER);
        text("Top Scores", cx, 265);

        textSize(14);
        if (topList.isEmpty() || topList.equals("empty")) {
            fill(120);
            text("Sem pontuações ainda.", cx, 292);
        } else {
            String[] entries = topList.split(",");
            int y = 292;
            for (int i = 0; i < entries.length; i++) {
                fill(i == 0 ? color(200, 150, 0) : 80);
                text((i + 1) + ".  " + entries[i].replace(":", "   —   "), cx, y);
                y += 22;
            }
        }

        if (gamePending) {
            int elapsed = (int)(System.currentTimeMillis() - timerStart);
            int remaining = Math.max(0, (timerDuration - elapsed) / 1000);
            fill(30);
            textSize(12);
            textAlign(CENTER);
            text("3 jogadores encontrados! A começar em...", cx, 460);
            textSize(16);
            fill(50, 130, 200);
            text(remaining + "s", cx, 485);
        } else if (waitingForGame) {
            fill(50, 130, 200);
            textSize(14);
            textAlign(CENTER);
            text("À espera de outros jogadores...", cx, 480);
        } else if (gameCreatedWaiting) {
            fill(50, 130, 200);
            textSize(14);
            textAlign(CENTER);
            text("À espera que uma partida termine...", cx, 480);
        }

        if (errorMessage.length() > 0) {
            fill(200, 30, 30);
            textSize(13);
            textAlign(CENTER);
            text(errorMessage, cx, 520);
        }
    }

    // ECRÃ DE JOGO

    void drawGame() {

        background(245, 245, 220);

        // HUD — tempo restante
        long elapsed = System.currentTimeMillis() - gameStartTime;
        int remaining = (int) Math.max(0, 120 - elapsed / 1000);
        int mins = remaining / 60;
        int secs = remaining % 60;
        String timerStr = mins + ":" + (secs < 10 ? "0" : "") + secs;
        fill(30);
        textAlign(RIGHT);
        textSize(22);
        text(timerStr, WIN_WIDTH - 15, 30);

        // Objectos
        for (ObjectData o : objects) {
            noStroke();
            if (o.type.equals("edible")) {
                fill(50, 200, 50); // verde
            } else {
                fill(220, 50, 50); // vermelho
            }
            ellipse(o.x, o.y, o.radius * 2, o.radius * 2);
        }

        // Jogadores
        for (Player p : players) {
            float r = p.radius();
            boolean isSelf = p.username.equals(usernameField);

            // Círculo do avatar (preto)
            fill(30);
            strokeWeight(3);
            if (isSelf) {
                stroke(50, 100, 220); // azul para o próprio
            } else {
                stroke(220, 50, 50);  // vermelho para os outros
            }
            ellipse(p.x, p.y, r * 2, r * 2);

            // Linha de direção
            stroke(255);
            strokeWeight(2);
            float dx = (float) Math.cos(p.angle) * (r + 6);
            float dy = (float) Math.sin(p.angle) * (r + 6);
            line(p.x, p.y, p.x + dx, p.y + dy);

            // Nome e pontuação acima do avatar
            noStroke();
            fill(30);
            textAlign(CENTER);
            textSize(11);
            text(p.username + " [" + p.score + "]", p.x, p.y - r - 5);
        }
    }

    // ECRÃ DE FIM DE JOGO

    void drawGameOver() {

        fill(30);
        textSize(28);
        textAlign(CENTER);
        text("Game Over", WIN_WIDTH / 2, 55);

        // Resultado desta partida
        fill(30);
        textSize(18);
        text("Resultado da Partida", WIN_WIDTH / 2, 100);
        textSize(15);
        if (gameOverScores.isEmpty()) {
            fill(120);
            text("Partida encerrada.", WIN_WIDTH / 2, 130);
        } else {
            String[] entries = gameOverScores.split(",");
            int y = 130;
            for (int i = 0; i < entries.length; i++) {
                String[] parts = entries[i].split(":");
                String label = parts.length >= 2
                    ? parts[0] + "  —  " + parts[1] + " capturas"
                    : entries[i];
                fill(i == 0 ? color(200, 150, 0) : 80);
                text((i + 1) + ".  " + label, WIN_WIDTH / 2, y);
                y += 25;
            }
        }

        // Top pontuações globais
        fill(30);
        textSize(17);
        text("Top Global", WIN_WIDTH / 2, 290);
        textSize(14);
        if (topList.isEmpty() || topList.equals("empty")) {
            fill(120);
            text("Sem pontuações ainda.", WIN_WIDTH / 2, 318);
        } else {
            String[] entries = topList.split(",");
            int y = 318;
            for (int i = 0; i < entries.length; i++) {
                fill(i == 0 ? color(200, 150, 0) : 80);
                text((i + 1) + ".  " + entries[i].replace(":", "   —   "), WIN_WIDTH / 2, y);
                y += 22;
            }
        }

        if (isMouseOver(300, WIN_HEIGHT - 90, 200, 45)) fill(50, 130, 200);
        else fill(70, 150, 220);
        noStroke();
        rect(300, WIN_HEIGHT - 90, 200, 45, 5);
        fill(255);
        textAlign(CENTER);
        textSize(15);
        text("Voltar ao Lobby", WIN_WIDTH / 2, WIN_HEIGHT - 61);
    }

    // INPUT — TECLADO

    public void keyPressed() {
        lock.lock();
        Screen screen;
        String uname;
        try {
            screen = currentScreen;
            uname = usernameField;
        } finally {
            lock.unlock();
        }

        if (screen == Screen.LOGIN) {
            if (key == TAB) {
                typingUsername = !typingUsername;
            } else if (key == ENTER || key == RETURN) {
                doLogin();
            } else if (key == BACKSPACE) {
                if (typingUsername && usernameField.length() > 0)
                    usernameField = usernameField.substring(0, usernameField.length() - 1);
                else if (!typingUsername && passwordField.length() > 0)
                    passwordField = passwordField.substring(0, passwordField.length() - 1);
            } else if (key != CODED && key != DELETE) {
                if (typingUsername) usernameField += key;
                else passwordField += key;
            }
        } else if (screen == Screen.GAME) {
            if (key == 'w' || key == 'W') network.send("INPUT " + uname + " forward press");
            if (key == 'a' || key == 'A') network.send("INPUT " + uname + " left press");
            if (key == 'd' || key == 'D') network.send("INPUT " + uname + " right press");
        }
    }

    public void keyReleased() {
        lock.lock();
        Screen screen;
        String uname;
        try {
            screen = currentScreen;
            uname = usernameField;
        } finally {
            lock.unlock();
        }

        if (screen == Screen.GAME) {
            if (key == 'w' || key == 'W') network.send("INPUT " + uname + " forward release");
            if (key == 'a' || key == 'A') network.send("INPUT " + uname + " left release");
            if (key == 'd' || key == 'D') network.send("INPUT " + uname + " right release");
        }
    }

    // INPUT — RATO

    public void mousePressed() {
        lock.lock();
        Screen screen;
        boolean canPlay;
        try {
            screen = currentScreen;
            canPlay = !waitingForGame && !gamePending;
        } finally {
            lock.unlock();
        }

        if (screen == Screen.LOGIN) {
            if (isMouseOver(300, 180, 300, 40)) typingUsername = true;
            if (isMouseOver(300, 260, 300, 40)) typingUsername = false;
            if (isMouseOver(300, 340, 140, 45)) doRegister();
            if (isMouseOver(460, 340, 140, 45)) doLogin();
        } else if (screen == Screen.LOBBY) {
            if (isMouseOver(300, 115, 200, 45) && canPlay) doPlay();
            if (isMouseOver(300, 172, 200, 45)) doLogout();
        } else if (screen == Screen.GAME_OVER) {
            if (isMouseOver(300, WIN_HEIGHT - 90, 200, 45)) doBackToLobby();
        }
    }

    // AÇÕES DO UTILIZADOR

    void doRegister() {
        lock.lock();
        String uname, pword;
        try {
            uname = usernameField;
            pword = passwordField;
        } finally {
            lock.unlock();
        }

        if (uname.isEmpty() || pword.isEmpty()) {
            lock.lock();
            try { errorMessage = "Preenche ambos os campos."; }
            finally { lock.unlock(); }
            return;
        }
        lock.lock();
        try { errorMessage = ""; lastResponse = ""; }
        finally { lock.unlock(); }
        network.send("REGISTER " + uname + " " + pword);
    }

    void doLogin() {
        lock.lock();
        String uname, pword;
        try {
            uname = usernameField;
            pword = passwordField;
        } finally {
            lock.unlock();
        }

        if (uname.isEmpty() || pword.isEmpty()) {
            lock.lock();
            try { errorMessage = "Preenche ambos os campos."; }
            finally { lock.unlock(); }
            return;
        }
        lock.lock();
        try { errorMessage = ""; lastResponse = ""; }
        finally { lock.unlock(); }
        network.send("LOGIN " + uname + " " + pword);
    }

    void doLogout() {
        lock.lock();
        try { errorMessage = ""; waitingForGame = false; gamePending = false; }
        finally { lock.unlock(); }
        network.send("LOGOUT");
    }

    void doPlay() {
        lock.lock();
        try { errorMessage = ""; }
        finally { lock.unlock(); }
        network.send("PLAY");
    }

    void doBackToLobby() {
        lock.lock();
        try {
            currentScreen = Screen.LOBBY;
            players.clear();
            objects.clear();
            gameOverScores = "";
        } finally {
            lock.unlock();
        }
        network.send("TOP");
    }

    // PROCESSAR RESPOSTAS DO SERVIDOR

    void onServerMessage(String msg) {
        msg = msg.trim();
        if (!msg.startsWith("STATE ")) System.out.println("[SERVER] " + msg);

        lock.lock();
        try {
            if (msg.startsWith("OK logged_in")) {
                currentScreen = Screen.LOBBY;
                lastResponse = "Login successful!";
                errorMessage = "";
                waitingForGame = false;
                gamePending = false;
                network.send("TOP");
            } else if (msg.startsWith("OK registered")) {
                lastResponse = "Account created! Please login.";
                errorMessage = "";
            } else if (msg.startsWith("OK logged_out")) {
                currentScreen = Screen.LOGIN;
                lastResponse = "";
                errorMessage = "";
                usernameField = "";
                passwordField = "";
            } else if (msg.startsWith("ERROR")) {
                errorMessage = msg.length() > 6 ? msg.substring(6) : "Erro desconhecido";
                lastResponse = "";
            } else if (msg.startsWith("WAITING")) {
                waitingForGame = true;
                errorMessage = "";
            } else if (msg.startsWith("GAME_PENDING")) {
                waitingForGame = true;
                gamePending = true;
                timerStart = System.currentTimeMillis();
                timerDuration = 30000;
                errorMessage = "";
            } else if (msg.startsWith("GAME_CREATED_WAITING")) {
                gameCreatedWaiting = true;
                gamePending = false;
                waitingForGame = false;
            } else if (msg.startsWith("GAME_START")) {
                waitingForGame = false;
                gamePending = false;
                if (msg.length() > 11) {
                    try { gamePlayers = Integer.parseInt(msg.substring(11).trim()); }
                    catch (NumberFormatException e) { gamePlayers = 0; }
                }
                currentScreen = Screen.GAME;
                gameStartTime = System.currentTimeMillis();
                errorMessage = "";
            } else if (msg.startsWith("TOP_LIST")) {
                topList = msg.length() > 9 ? msg.substring(9) : "";
            } else if (msg.startsWith("GAME_OVER")) {
                waitingForGame = false;
                gamePending = false;
                gameOverScores = msg.length() > 9 ? msg.substring(9).trim() : "";
                currentScreen = Screen.GAME_OVER;
                network.send("TOP");
            } else if (msg.startsWith("STATE ")) {
                // Formato: P:user:x:y:vx:vy:angle:mass:score;...|O:id:type:x:y:r;...
                players.clear();
                objects.clear();
                String stateData = msg.substring(6).trim();
                String[] halves = stateData.split("\\|");

                if (halves.length >= 1 && !halves[0].isEmpty()) {
                    for (String pstr : halves[0].split(";")) {
                        String[] f = pstr.split(":");
                        if (f.length >= 9 && f[0].equals("P")) {
                            try {
                                players.add(new Player(
                                    f[1],
                                    Float.parseFloat(f[2]),  // x
                                    Float.parseFloat(f[3]),  // y
                                    Float.parseFloat(f[6]),  // angle
                                    Float.parseFloat(f[7]),  // mass
                                    Integer.parseInt(f[8])   // score
                                ));
                            } catch (NumberFormatException e) { /* skip malformed */ }
                        }
                    }
                }

                if (halves.length >= 2 && !halves[1].isEmpty()) {
                    for (String ostr : halves[1].split(";")) {
                        String[] f = ostr.split(":");
                        if (f.length >= 6 && f[0].equals("O")) {
                            try {
                                objects.add(new ObjectData(
                                    Integer.parseInt(f[1]),  // id
                                    f[2],                    // type
                                    Float.parseFloat(f[3]),  // x
                                    Float.parseFloat(f[4]),  // y
                                    Float.parseFloat(f[5])   // radius
                                ));
                            } catch (NumberFormatException e) { /* skip malformed */ }
                        }
                    }
                }
            }
        } finally {
            lock.unlock();
        }
    }

    // UTILIDADES

    boolean isMouseOver(int x, int y, int w, int h) {
        return mouseX >= x && mouseX <= x + w && mouseY >= y && mouseY <= y + h;
    }

    // THREAD DE REDE

    class NetworkThread extends Thread {
        String host;
        int port;
        Socket socket;
        BufferedReader in;
        PrintWriter out;

        NetworkThread(String host, int port) {
            this.host = host;
            this.port = port;
            this.setDaemon(true);
        }

        public void run() {
            try {
                socket = new Socket(host, port);
                in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                PrintWriter localOut = new PrintWriter(socket.getOutputStream(), true);
                lock.lock();
                try { out = localOut; }
                finally { lock.unlock(); }
                System.out.println("Ligado ao servidor " + host + ":" + port);

                String line;
                while ((line = in.readLine()) != null) {
                    onServerMessage(line);
                }
            } catch (IOException e) {
                System.err.println("Erro de rede: " + e.getMessage());
            }
            lock.lock();
            try {
                out = null;
                errorMessage = "Sem ligação ao servidor.";
            } finally {
                lock.unlock();
            }
        }

        void send(String msg) {
            lock.lock();
            try {
                if (out != null) {
                    out.println(msg);
                    System.out.println("[CLIENT] " + msg);
                } else {
                    errorMessage = "Sem ligação ao servidor.";
                }
            } finally {
                lock.unlock();
            }
        }
    }

    // MAIN

    public static void main(String[] args) {
        PApplet.main("GameClient");
    }
}