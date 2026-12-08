/* @plugin
{
  "id": "builtin.smart-quotes",
  "name": "Guillemets «»",
  "version": "1.1",
  "author": "Expressive Keyboard",
  "description": "Mod: the quote mark \" becomes « or » on its own — depending on whether you open or close the quote. An example of the key event.",
  "icon": "«»",
  "permissions": ["read_text"],
  "enabledByDefault": false
}
*/

kb.on("key", function (e) {
  if (e.text !== "\"") return;
  var before = kb.textBefore(1);
  // A closing one — after a letter, a digit, the end of a phrase or an already open quote:
  // word" → «word», «" → «», (text)" → (text)». Otherwise it opens.
  // Before, « and „ counted as a phrase start, and two quotes in a row gave «« instead of «».
  var letter = before !== "" && before.toLowerCase() !== before.toUpperCase();
  var closing = letter || /[0-9.,!?;:…)\]]$/.test(before) || before === "«" || before === "„" || before === "“";
  return closing ? "»" : "«";
});
