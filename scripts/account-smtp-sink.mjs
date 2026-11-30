import {createServer as tcpServer} from "node:net";
import {createServer as httpServer} from "node:http";

const smtpPort = Number(process.argv[2]), controlPort = smtpPort + 1;
const token = process.env.ACCOUNT_TEST_SINK_TOKEN;
if (!token || !Number.isInteger(smtpPort) || smtpPort < 1024 || controlPort > 65535) throw Error("Scratch sink arguments required");
const messages = new Map();

const smtp = tcpServer(socket => {
    let buffer = "", recipient = "", data = null;
    socket.setTimeout(10000, () => socket.destroy());
    socket.on("error", () => socket.destroy());
    socket.write("220 account-fixture.invalid\r\n");
    socket.on("data", chunk => {
        buffer += chunk.toString("ascii");
        if (buffer.length + (data?.length ?? 0) > 65536) { socket.destroy(); return; }
        let newline;
        while ((newline = buffer.indexOf("\r\n")) >= 0) {
            const line = buffer.slice(0, newline);
            buffer = buffer.slice(newline + 2);
            if (data !== null) {
                if (line !== ".") { data += line + "\r\n"; continue; }
                const otp = data.replace(/=\r\n/g, "").match(/<strong>([0-9]{6})<\/strong>/)?.[1];
                if (recipient.startsWith("fail.") || !otp) socket.write("554 Fixture rejected\r\n");
                else {
                    messages.set(recipient, [...(messages.get(recipient) ?? []), otp]);
                    socket.write("250 Accepted\r\n");
                }
                data = null;
            } else if (/^(EHLO|HELO|MAIL FROM:|RSET)/i.test(line)) socket.write("250 Fixture\r\n");
            else if (/^RCPT TO:/i.test(line)) {
                recipient = line.match(/<([a-z0-9.]+@example\.invalid)>/i)?.[1]?.toLowerCase() ?? "";
                socket.write(recipient ? "250 Recipient\r\n" : "550 Fixture address required\r\n");
            } else if (line.toUpperCase() === "DATA" && recipient) {
                data = "";
                socket.write("354 Send body\r\n");
            } else if (line.toUpperCase() === "QUIT") { socket.end("221 Bye\r\n"); return; }
            else socket.write("500 Unsupported\r\n");
        }
    });
});

const control = httpServer((req, res) => {
    if (req.method !== "GET" || req.headers.authorization !== `Bearer ${token}`) { res.writeHead(403).end(); return; }
    const email = new URL(req.url, "http://127.0.0.1").searchParams.get("email");
    res.writeHead(200, {"Content-Type": "text/plain", "Cache-Control": "no-store"}).end((messages.get(email) ?? []).join("\n"));
});

await Promise.all([[smtp, smtpPort], [control, controlPort]].map(([server, port]) => new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(port, "127.0.0.1", resolve);
})));
console.log("PASS isolated SMTP sink is listening");
