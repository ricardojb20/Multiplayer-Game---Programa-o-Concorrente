# Compilar e arrancar servidor
cd programa/server
erlc login_manager.erl game_manager.erl game_loop.erl server.erl
erl -s server start

# Compilar e arrancar cliente
cd programa/client
javac -cp lib/core.jar GameClient.java
java -cp .:lib/core.jar GameClient