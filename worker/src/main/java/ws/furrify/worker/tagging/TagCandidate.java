/*
 * furrify-worker-service - Furrify Workspace Project
 * Copyright © 2026 FurrifyWS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package ws.furrify.worker.tagging;

import java.util.Objects;

/**
 * Tag candidate extracted from a book description.
 * {@code keepIfUnmatched} marks high-confidence candidates kept even if no existing tag or alias matches.
 */
public final class TagCandidate {

    private final String name;
    private final String raw;
    private final String strategy;
    private final double confidence;
    private final boolean keepIfUnmatched;

    public TagCandidate(String name, String raw, String strategy, double confidence, boolean keepIfUnmatched) {
        this.name = Objects.requireNonNull(name);
        this.raw = raw;
        this.strategy = strategy;
        this.confidence = confidence;
        this.keepIfUnmatched = keepIfUnmatched;
    }

    public String getName() {
        return name;
    }

    public String getRaw() {
        return raw;
    }

    public String getStrategy() {
        return strategy;
    }

    public double getConfidence() {
        return confidence;
    }

    public boolean isKeepIfUnmatched() {
        return keepIfUnmatched;
    }

    /** Keeps the higher-confidence candidate and preserves {@code keepIfUnmatched} if either sets it. */
    TagCandidate merge(TagCandidate other) {
        TagCandidate best = other.confidence > confidence ? other : this;
        return new TagCandidate(name, best.raw, best.strategy, Math.max(confidence, other.confidence),
                keepIfUnmatched || other.keepIfUnmatched);
    }

    @Override
    public String toString() {
        return name + " (" + strategy + ", " + confidence + (keepIfUnmatched ? ", keep" : "") + ")";
    }
}
