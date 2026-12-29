// Puts the page and the addresses of this deployment into dist/.
import { cpSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'

const { custom } = JSON.parse(readFileSync('amplify_outputs.json', 'utf8'))
mkdirSync('dist', { recursive: true })
cpSync('web/index.html', 'dist/index.html')
writeFileSync('dist/config.js', `const config = ${JSON.stringify(custom)}\n`)
