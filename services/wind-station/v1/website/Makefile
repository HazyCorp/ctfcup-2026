CC = gcc
CFLAGS = -O2 -std=c11 -D_GNU_SOURCE -Wall -Wextra
LDFLAGS = -lpthread

BIN = wind-landing
SRC = src/main.c src/http.c src/pages.c src/proxy.c src/files.c

$(BIN): $(SRC) src/http.h src/pages.h src/proxy.h src/files.h
	$(CC) $(CFLAGS) -Isrc -o $(BIN) $(SRC) $(LDFLAGS)

clean:
	rm -f $(BIN)

.PHONY: clean
