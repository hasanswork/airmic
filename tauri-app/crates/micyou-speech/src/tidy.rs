//! Leaves out "um", "uh", "hmm" and the marks a pause around them left behind.

/// A comma after one of these comes from the hesitation, not from the sentence.
const NO_COMMA_AFTER: &[&str] = &[
    "a", "about", "an", "and", "are", "as", "at", "be", "because", "but", "by", "can", "could", "did", "do", "does",
    "for", "from", "get", "give", "had", "has", "have", "he", "her", "his", "i", "i'll", "i'm", "if", "in", "into",
    "is", "it", "it's", "just", "like", "make", "may", "might", "must", "my", "need", "needs", "not", "of", "on",
    "or", "our", "send", "she", "should", "so", "some", "take", "than", "that", "that's", "the", "their", "these",
    "they", "this", "those", "to", "use", "want", "was", "we", "we'll", "we're", "were", "when", "where", "which",
    "will", "with", "would", "you", "your",
];
/// "Monday. Um. Or Tuesday." is one sentence with a pause in it.
const CARRIES_ON: &[&str] = &["and", "because", "but", "or", "which"];

fn bare(word: &str) -> &str {
    word.trim_matches(|c: char| !c.is_alphanumeric())
}

fn ends_sentence(word: &str) -> bool {
    word.ends_with(['.', '?', '!'])
}

/// The word repeats its letters in this order and holds nothing else.
fn drawn_out(word: &str, letters: &str) -> bool {
    let mut squeezed: Vec<char> = word.chars().collect();
    squeezed.dedup();
    squeezed.iter().copied().eq(letters.chars())
}

fn is_filler(before: Option<&str>, word: &str, after: Option<&str>) -> bool {
    let core = bare(word);
    let low = core.to_lowercase();
    // "uh oh" and "uh-huh" (one word here) mean something.
    if after.is_some_and(|w| bare(w).eq_ignore_ascii_case("oh")) && low == "uh" {
        return false;
    }
    let marked = word.ends_with([',', '.', '?', '!']);
    let number = before.is_some_and(|w| w.ends_with(|c: char| c.is_ascii_digit()));
    // "50 um" is a size, "100 Ah" a battery.
    if number && (!marked || low == "ah") {
        return false;
    }
    if ["um", "uhm", "uh", "erm"].iter().any(|f| drawn_out(&low, f)) {
        return true;
    }
    if drawn_out(&low, "hm") || (drawn_out(&low, "m") && low.len() > 2) {
        return true;
    }
    if low == "er" {
        // "the ER" is a place.
        return core != "ER";
    }
    if drawn_out(&low, "ah") {
        return marked;
    }
    // Also a noun: only where it stands apart.
    low == "hum" && marked && before.is_none_or(|w| w.ends_with([',', '.', '?', '!']))
}

fn capital(word: &str) -> String {
    let mut chars = word.chars();
    match chars.next() {
        // "iPhone" stays as it is.
        Some(first) if !word.chars().any(char::is_uppercase) => first.to_uppercase().chain(chars).collect(),
        _ => word.to_string(),
    }
}

pub fn tidy(text: &str) -> String {
    let words: Vec<&str> = text.split_whitespace().collect();
    let mut out: Vec<String> = Vec::with_capacity(words.len());
    // Set after a filler: did it stand as a sentence of its own?
    let mut dropped: Option<bool> = None;
    for (i, word) in words.iter().enumerate() {
        let before = i.checked_sub(1).map(|i| words[i]);
        if is_filler(before, word, words.get(i + 1).copied()) {
            if let Some(last) = out.last_mut() {
                if ends_sentence(word) && !ends_sentence(last) {
                    // The filler closed the sentence; its mark stays.
                    let mark = &word[word.len() - 1..];
                    *last = format!("{}{mark}", last.trim_end_matches(','));
                } else if last.ends_with(',') {
                    let plain = last.trim_end_matches(',');
                    if NO_COMMA_AFTER.contains(&plain.to_lowercase().as_str()) {
                        *last = plain.to_string();
                    }
                }
            }
            dropped = Some(ends_sentence(word) && before.is_some_and(|w| w.ends_with('.')));
            continue;
        }
        let mut word = word.to_string();
        if let Some(alone) = dropped.take() {
            let low = word.to_lowercase();
            match out.last_mut() {
                Some(last) if alone && last.ends_with('.') && CARRIES_ON.contains(&low.as_str()) => {
                    last.pop();
                    last.push(',');
                    word = low;
                }
                Some(last) if !ends_sentence(last) => {}
                _ => word = capital(&word),
            }
        }
        out.push(word);
    }
    out.join(" ")
}

#[cfg(test)]
mod tests {
    use super::tidy;

    #[test]
    fn fillers_and_their_marks_go() {
        for (spoken, written) in [
            ("So, um, I think we should, UHH, send the price list.", "So I think we should send the price list."),
            ("Um, can you, um, open the settings page?", "Can you open the settings page?"),
            ("Hmm, let me think. Ah, we need, hum, three switches.", "Let me think. We need three switches."),
            ("The main thing is er, the budget, and ah, the time.", "The main thing is the budget, and the time."),
            ("Please check the um cable length.", "Please check the cable length."),
            ("We need switches, um, cables, uh, and servers.", "We need switches, cables, and servers."),
            ("We can meet on Monday. Um. Or maybe on Tuesday.", "We can meet on Monday, or maybe on Tuesday."),
            ("That is done. Um. Call me later, uh.", "That is done. Call me later."),
            ("Is it ready, um? Uh, um, yes.", "Is it ready? Yes."),
            ("Um, iPhone cases.", "iPhone cases."),
            ("Um.", ""),
            ("", ""),
        ] {
            assert_eq!(tidy(spoken), written);
        }
    }

    #[test]
    fn real_words_stay() {
        for text in [
            "Uh oh, the fan has a hum, and it is loud.",
            "Use 50 um fiber, a 100 Ah, 12 V battery and 5 mm screws.",
            "They took him to the ER. Uh-huh, I know.",
            "The umbrella, the error and the hammer are here.",
            "It is Monday. Or is it Tuesday?",
        ] {
            assert_eq!(tidy(text), text);
        }
    }
}
