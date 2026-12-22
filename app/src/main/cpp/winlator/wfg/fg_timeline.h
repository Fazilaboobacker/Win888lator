// Win888lator (docs/SD888.md, "Even frames"): when, between two real frames, each frame of a WFG session belongs.
//
// A fixed multiplier is only even when the game's rate times the multiplier is exactly the screen's rate: 20 fps doubled
// is 40, and on a 60 Hz screen those 40 are shown for one and two refreshes in turn. Here every refresh gets a frame of its
// own instead, drawn for the moment it is shown at, whatever the game's rate is: 20, 23 or 17 fps all move evenly at 60.
//
// Pure arithmetic on times, no Vulkan and no clock of its own: tested on a PC against a simulated screen.
#pragma once
#include <cstdint>

namespace fgtime {

/** Most frames one real frame can turn into: 60 Hz down to 12 fps, 120 Hz down to 24 fps. */
constexpr uint32_t kMaxOutputs = 5;

struct Plan {
    uint32_t count = 0;                // frames to present for this real frame
    float    t[kMaxOutputs] = {};      // where each lies between the previous real frame (0) and this one (1)
    bool     lastIsReal = true;        // the last one is the real frame itself: nothing to generate for it
    uint32_t generated() const { return lastIsReal ? count - 1u : count; }
};

class Timeline {
public:
    void reset() { have_ = false; }
    bool running() const { return have_; }

    // A real frame reached the renderer at nowNs. queueEndNs: when the last image already queued comes on screen (in the
    // past when the queue has run dry). periodNs: one refresh. maxOutputs: images that can be presented for one frame.
    Plan next(uint64_t nowNs, uint64_t queueEndNs, double periodNs, uint32_t maxOutputs) {
        if (maxOutputs > kMaxOutputs) maxOutputs = kMaxOutputs;
        if (maxOutputs == 0) maxOutputs = 1;
        const double gap = have_ ? (double)(int64_t)(nowNs - lastNs_) : 0.0;
        lastNs_ = nowNs;
        // First frame, or a pause (a menu, a loading screen): nothing to place it against.
        if (!have_ || gap > kPauseNs || periodNs <= 0.0) {
            have_ = true;
            seen_ = 0;
            content_ = shown_ = 0.0;
            clock_ = nowNs;
            interval_ = 0.0;
            slack_ = kNoSlack;
            slackFor_ = 0;
            return realOnly();
        }
        // Content time runs on a smoothed copy of the arrival times: the game's motion is even, the moment its frames
        // get here is not. One hitch moves the estimate a little, a lasting change of rate moves it within a few frames.
        interval_ = interval_ <= 0.0 ? gap : interval_ + (clampd(gap, interval_ * 0.5, interval_ * 2.0) - interval_) * 0.12;
        const double before = content_;
        const double arrived = (double)(int64_t)(nowNs - clock_);
        double at = before + interval_;
        const double off = arrived - at;
        at = off > interval_ || off < -interval_ ? arrived : at + off * 0.12;
        if (at < before + interval_ * 0.35) at = before + interval_ * 0.35;
        content_ = at;
        // The clock follows the newest frame, so the numbers stay small.
        clock_ += (uint64_t)before;
        content_ -= before;
        shown_ -= before;
        const double span = content_;          // the previous real frame is at 0 now
        if (++seen_ < 3) {
            shown_ = content_;
            return realOnly();
        }

        // How much is still queued when a frame arrives. Always more than needed: take one refresh out of the delay.
        double step = periodNs;
        const double slack = ((double)(int64_t)(queueEndNs - nowNs)) / periodNs;
        if (slack < slack_) slack_ = slack;
        bool skip = false;
        if (++slackFor_ >= kSlackFrames) {
            skip = slack_ > kSlackSpare;
            slack_ = kNoSlack;
            slackFor_ = 0;
        }

        // Close to a whole number of refreshes per real frame (20 or 30 fps at 60 Hz): stretch or shorten the steps by up
        // to 5%, which the eye does not see, until the last one lands on the real frame. That one needs no generating.
        const double fits = (double)(int64_t)(span / step + 0.5);
        if (fits >= 1.0 && fits <= (double)maxOutputs && span / step > fits - 0.06 && span / step < fits + 0.06) {
            const double left = span - shown_;
            double n = (double)(int64_t)(left / step + 0.5);
            if (n < 1.0) n = 1.0;
            step = clampd(left / n, step * 0.95, step * 1.05);
        }

        double first = shown_ + step * (skip ? 2.0 : 1.0);
        if (first < span * 0.02) first = span * 0.02;     // fell behind the previous real frame: go on from there
        const double end = span + step * 0.12;
        uint32_t n = first <= end ? 1u + (uint32_t)((end - first) / step) : 1u;
        if (n > maxOutputs) {
            // Slower than maxOutputs a frame: spread them over the whole pair, ending on the real frame.
            n = maxOutputs;
            step = n > 1 ? (span - first) / (double)(n - 1) : 0.0;
        }
        Plan p;
        p.count = n;
        double last = first;
        for (uint32_t k = 0; k < n; k++) {
            last = first + step * (double)k;
            p.t[k] = (float)clampd(last / span, 0.02, 1.0);
        }
        // Within an eighth of a refresh of the real frame: show that one, it is sharper and costs nothing.
        p.lastIsReal = last >= span - periodNs * 0.13;
        if (p.lastIsReal) p.t[n - 1] = 1.0f;
        shown_ = last;
        return p;
    }

private:
    static constexpr double   kPauseNs = 250e6;
    static constexpr double   kNoSlack = 1e9;
    static constexpr double   kSlackSpare = 1.15;    // refreshes
    static constexpr uint32_t kSlackFrames = 40;

    static double clampd(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }
    static Plan realOnly() { Plan p; p.count = 1; p.t[0] = 1.0f; p.lastIsReal = true; return p; }

    bool     have_ = false;
    uint32_t seen_ = 0;
    uint64_t lastNs_ = 0;
    uint64_t clock_ = 0;          // content time 0
    double   content_ = 0.0;      // the newest real frame
    double   shown_ = 0.0;        // the last frame handed to the screen
    double   interval_ = 0.0;
    double   slack_ = kNoSlack;   // least seen since slackFor_ started counting
    uint32_t slackFor_ = 0;
};

} // namespace fgtime
