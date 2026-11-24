CXX = g++
CXXFLAGS = -O2 -std=c++17 -pthread -Wall -Wextra
LDFLAGS = -pthread

BIN = kviatord
SRC = src/main.cpp src/http.cpp src/store.cpp

$(BIN): $(SRC) src/http.hpp src/store.hpp
	$(CXX) $(CXXFLAGS) -Isrc -o $(BIN) $(SRC) $(LDFLAGS)

clean:
	rm -f $(BIN)

.PHONY: clean
