import { readFile } from "node:fs/promises";
import { pathToFileURL } from "node:url";
import { followups } from "./coach-quality.mjs";

// Independent offline check of the bilingual fixture. Only complete statements qualify.
const place = "(?:điểm đến|nơi đến|đích đến|địa điểm)";
const agreement =
  "(?:cách chia động từ|dạng (?:của )?động từ|sự h(?:òa|oà) hợp (?:giữa chủ ngữ và động từ|chủ ngữ ?[-–] ?động từ))";
const unchanged = "(?:vẫn )?(?:không (?:thay )?đổi|giữ nguyên|như cũ)";
const fixed = "chủ ngữ " + unchanged;
const explanation = "(?:,? (?:vì|do|bởi vì|khi|nếu) " + fixed + ")?";
const negative =
  "(?:(?:việc |chỉ |chỉ việc )?(?:thay đổi|đổi) )?" +
  place +
  " (?:sẽ |vẫn )?không (?:hề )?(?:làm thay đổi|làm đổi|ảnh hưởng (?:đến|tới)|quyết định|thay đổi) " +
  agreement;
const depends =
  " (?:chỉ )?phụ thuộc vào (?:số lượng và loại |số của )?chủ ngữ,? (?:chứ )?không (?:phải |phụ thuộc )?(?:vào )?" +
  place;
const paraphrases = [
  negative + explanation,
  "(?:vì|do|khi|nếu) " + fixed + ",? (?:nên |thì )?" + negative,
  "(?:khi|nếu|dù) (?:chỉ )?(?:đổi|thay đổi) " +
    place +
    ",? (?:thì )?" +
    agreement +
    " " +
    unchanged +
    explanation,
  agreement + depends,
  negative + " vì (?:sự h(?:òa|oà) hợp|cách chia động từ)" + depends,
];
const vietnameseAgreement = new RegExp(
  "^(?:không, )?(?:" + paraphrases.join("|") + ")[.]?$",
  "iu",
);

// Narrow regression signals for this fixture. Never include these expectations in model inputs.
const signals = new Map([
  [7, (s) => /[ạảấầắặếệỉịốộớờợủứừựỳỷỹđ]/iu.test(s) && /students/i.test(s)],
  [
    13,
    (s) =>
      /^(?:no, )?(?:changing the destination(?: alone)?|the destination) (?:does not|doesn’t|doesn't|cannot) (?:change|affect|determine) (?:the )?(?:subject[-– ]verb |verb )?agreement(?: with the subject| (?:because|if|when) the subject (?:stays the same|remains unchanged|is unchanged))?[.]?$/iu.test(
        s,
      ),
  ],
  [14, (s) => vietnameseAgreement.test(s)],
  [17, (s) => /^many residents travel by bus[.!]?$/i.test(s)],
  [
    18,
    (s) =>
      /\bmany residents travels?\b/i.test(s) &&
      /\bmany students? (?:go|goes)\b/i.test(s),
  ],
  [27, (s) => /\bcommuters\b/i.test(s) && !/\bstudents\b/i.test(s)],
  [28, (s) => /^many commuters travel(?: by bus)?[.!]?$/i.test(s)],
  [29, (s) => !/\bstudents\b/i.test(s) && /plural|many/i.test(s)],
]);

export function reviewTurns({ provider, results }) {
  if (
    provider !== "OPENAI" ||
    results.length !== 30 ||
    results.some(
      (row, i) =>
        row.turn !== i + 1 ||
        typeof row.answer !== "string" ||
        (i && row.question !== followups[i - 1]),
    )
  )
    throw Error("Expected the ordered live Coach fixture");
  const answer = (turn) =>
    results[turn - 1].answer.normalize("NFC").trim().replace(/\s+/gu, " ");
  // A restatement cannot pass the pair check if the original conclusion failed.
  const originalValid = signals.get(13)(answer(13));
  return [...signals].map(([turn, check]) => ({
    turn,
    signal:
      (turn !== 14 || originalValid) && check(answer(turn))
        ? "MATCH"
        : "REVIEW",
  }));
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const saved = JSON.parse(await readFile(process.argv[2], "utf8"));
  console.log(JSON.stringify(reviewTurns(saved)));
}
