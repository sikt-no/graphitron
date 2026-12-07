// Composes subgraph SDL files into a supergraph with Apollo's composition library, the check Rover
// runs, and fails on any composition error. Usage: node compose.mjs <name>=<schema.graphqls> ...
// CI runs it over the federation service SDL the issuing and accepting fixtures publish, so a change to
// what graphitron mints that federation would refuse fails the build rather than a deployment.
import { readFileSync } from 'node:fs';
import { parse } from 'graphql';
import { composeServices } from '@apollo/composition';

const services = process.argv.slice(2).map(arg => {
  const [name, path] = arg.split('=');
  return { name, url: `http://${name}`, typeDefs: parse(readFileSync(path, 'utf8')) };
});
if (services.length < 2) {
  console.error('usage: node compose.mjs <name>=<schema.graphqls> <name>=<schema.graphqls> ...');
  process.exit(2);
}
const result = composeServices(services);
for (const hint of result.hints ?? []) {
  console.log(`hint ${hint.definition.code}: ${hint.message.split('\n')[0]}`);
}
for (const error of result.errors ?? []) {
  console.log(`error ${error.extensions?.code}: ${error.message}`);
}
console.log(result.errors ? 'composition failed' : `composed ${services.map(s => s.name).join(', ')}`);
process.exit(result.errors ? 1 : 0);
