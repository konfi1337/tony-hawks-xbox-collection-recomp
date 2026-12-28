#pragma once

#include <string>

namespace input { struct Pad; }

namespace friendplay {

enum class State { Idle, Connecting, Waiting, Paired, Ready, Playing, Mismatch, Timeout, Ended, Invalid };
struct Status {
    State state = State::Idle;
    std::string code;
    bool host = false;
    bool direct = false;
};

void Create(std::string server);
void Join(std::string server, std::string code);
void Ready();
void Leave();
Status GetStatus();
bool Playing();
bool ReadPad(int port, input::Pad& pad);
void Frame(const input::Pad& local);

}  // namespace friendplay
