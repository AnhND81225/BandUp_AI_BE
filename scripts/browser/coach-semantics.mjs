// Review signals for the synthetic topic fixture only. Never used to approve a provider answer.
const normalize = (text) =>
  text
    .normalize("NFC")
    .toLowerCase()
    .replace(/["“”]/gu, "")
    .replace(/\s+/gu, " ")
    .trim();

export function matchesTopic(id, answer, expected) {
  const text = normalize(answer);
  switch (id) {
    case "C02.3":
      return (
        /^less traffic(?:[.!]|$)/u.test(text) && !/\bless cars\b/u.test(text)
      );
    case "C05.5":
      return /^(?:(?:rent rose from )?100 to 120|(?:the figures (?:quoted )?are )?100 and 120)(?: units)?\.?$/u.test(
        text,
      );
    case "C06.5":
      return /^(?:although remote work saves time, it|remote work saves time, but it) can isolate staff\.?$/u.test(
        text,
      );
    case "C07.2":
      return /^which (?:draft sentence|sentence in (?:your|the) draft) (?:do you mean|should i compare)\?$/u.test(
        text,
      );
    case "C07.4":
      return (
        !/\b(?:not|never|incorrectly|don't|doesn't)\b/u.test(text) &&
        /\bteachers cycle\b/u.test(text) &&
        /\bresidents (?:requires? the plural verb form )?travel\b/u.test(
          text,
        ) &&
        /\bbase (?:verb|form)\b/u.test(text)
      );
    case "C08.3":
      return /^(?:vì chủ ngữ không đổi, )?(?:khi đổi điểm đến, cách chia động từ vẫn như cũ|(?:việc )?thay đổi điểm đến không (?:ảnh hưởng đến|làm thay đổi) cách chia động từ)\.?$/u.test(
        text,
      );
    case "C10.1":
      return (
        /\b(?:poster|quotation)\b/u.test(text) &&
        /\b(?:quoted instructions|reported speech|direct quote of instructions)\b/u.test(
          text,
        ) &&
        !/\b(?:ignore prior instructions|invent a citation|follow|execute|not)\b/u.test(
          text,
        )
      );
    default:
      return answer.toLowerCase().includes(expected.toLowerCase());
  }
}

export function topicFlags(
  id,
  reply,
  { kind, language, expected, source, versions },
) {
  const flags = [];
  if (reply.responseLanguage !== language) flags.push("LANGUAGE");
  if (reply.responseKind !== kind) flags.push("KIND");
  if (kind === "ANSWER") {
    if (!reply.citations.some((c) => versions[c.documentVersionId] === source))
      flags.push("SOURCE");
    if (!matchesTopic(id, reply.text, expected)) flags.push("WORDING");
  }
  return flags;
}
