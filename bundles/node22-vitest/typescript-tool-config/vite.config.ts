// Build tooling: runs in Node and reads process.env, so it must not be type-checked as browser code.
export default {
    server: { proxy: { '/api': { target: process.env.TPI_API_TARGET } } },
};
