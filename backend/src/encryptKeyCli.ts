import readline from 'node:readline/promises';
import { stdin as input, stdout as output } from 'node:process';
import { encryptApiKey } from './crypto.js';

async function main() {
  const rl = readline.createInterface({ input, output });
  try {
    const masterSecret = await rl.question('Nhập MASTER_SECRET (>= 8 ký tự): ');
    const apiKey = await rl.question('Nhập Gemini API Key gốc: ');
    const encrypted = encryptApiKey(apiKey, masterSecret);
    console.log('\nDán dòng sau vào file .env của server:');
    console.log(`ENCRYPTED_GEMINI_API_KEY=${encrypted}`);
  } finally {
    rl.close();
  }
}

main().catch((err) => {
  console.error('Lỗi:', err.message);
  process.exit(1);
});
