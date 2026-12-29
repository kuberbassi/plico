import {readFile, writeFile, mkdir} from "node:fs/promises";
import {fileURLToPath} from "node:url";
import path from "node:path";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const source = path.join(root, "desktop/node_modules/@phosphor-icons/core");
const destination = path.join(root, "android/app/src/main/res/drawable");
const icons = [
  "archive","arrow-left","arrow-clockwise","arrow-counter-clockwise","book-open-text","caret-right",
  "check-square","clock","code","dots-three","download-simple","file-text","folder",
  "folder-plus","gear","github-logo","globe","envelope-simple","list-bullets","list-checks","magnifying-glass","monitor","moon","paperclip","plus",
  "quotes","sidebar-simple","shield-check","square","rows","columns","sun","table","minus","star","text-aa","text-align-left","text-b","text-h","text-italic","text-strikethrough","trash","upload-simple","x","bell",
];
await mkdir(destination,{recursive:true});

for (const [name,weight] of [...icons.map(name=>[name,"regular"]),["star","fill"],["bell","fill"]]) {
  const filename = name + (weight==="fill"?"-fill":"");
  const svg = await readFile(path.join(source,"assets",weight,filename+".svg"),"utf8");
  const paths = [...svg.matchAll(/<path\b[^>]*\bd="([^"]+)"[^>]*>/g)].map(match=>`    <path android:fillColor="#000000" android:pathData="${match[1]}"${match[0].includes('fill-rule="evenodd"')?' android:fillType="evenOdd"':''}/>`);
  if (!paths.length) throw new Error(`Unexpected SVG structure for ${filename}`);
  const xml = `<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="256" android:viewportHeight="256">\n${paths.join("\n")}\n</vector>\n`;
  await writeFile(path.join(destination,"ph_"+filename.replaceAll("-","_")+".xml"),xml);
}
await mkdir(path.join(root,"android/app/src/main/assets/licenses"),{recursive:true});
await writeFile(path.join(root,"android/app/src/main/assets/licenses/phosphor.txt"),await readFile(path.join(source,"LICENSE")));
