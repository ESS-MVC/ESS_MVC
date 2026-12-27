package com.ess.modules.portal.service;

import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Outbound email transport abstraction.
 * DefaultMailDeliveryClient connects over real TCP/SMTP (RFC 5321) to spring.mail.host:spring.mail.port
 * and throws if SMTP is unconfigured, unreachable, or rejects the recipient/message (4xx/5xx).
 */
public interface MailDeliveryClient {

    void send(String toEmail, String subject, String body);

    default void send(String toEmail, String subject, String body, String idempotencyKey) {
        send(toEmail, subject, body);
    }

    @Component
    @Slf4j
    class DefaultMailDeliveryClient implements MailDeliveryClient {

        @Value("${spring.mail.host:}")
        private String mailHost = "";

        @Value("${spring.mail.port:25}")
        private int mailPort = 25;

        @Value("${spring.mail.from:${SMTP_FROM:${MAIL_FROM:no-reply@ess.qnu.edu.vn}}}")
        private String mailFrom = "no-reply@ess.qnu.edu.vn";

        @Value("${spring.mail.timeout-ms:3000}")
        private int timeoutMs = 3000;

        @Value("${spring.mail.username:}")
        private String mailUsername = "";

        @Value("${spring.mail.password:}")
        private String mailPassword = "";

        @Value("${spring.mail.properties.mail.smtp.starttls.enable:false}")
        private boolean startTlsEnabled = false;

        @Value("${spring.mail.properties.mail.smtp.auth:false}")
        private boolean smtpAuthEnabled = false;

        private JavaMailSender javaMailSender;
        private boolean explicitSmtpOverride = false;

        @Autowired(required = false)
        public void setJavaMailSender(JavaMailSender javaMailSender) {
            this.javaMailSender = javaMailSender;
        }

        public void configureSmtp(String host, int port, String from) {
            configureSmtp(host, port, from, "", "", false);
        }

        public void configureSmtp(String host, int port, String from, String username, String password, boolean startTlsEnabled) {
            this.mailHost = host != null ? host.trim() : "";
            this.mailPort = port;
            if (from != null && !from.isBlank()) {
                this.mailFrom = from.trim();
            }
            this.mailUsername = username != null ? username.trim() : "";
            this.mailPassword = password != null ? password : "";
            this.startTlsEnabled = startTlsEnabled;
            this.smtpAuthEnabled = !this.mailUsername.isEmpty();
            this.explicitSmtpOverride = true;
        }

        @Override
        public void send(String toEmail, String subject, String body) {
            send(toEmail, subject, body, null);
        }

        @Override
        public void send(String toEmail, String subject, String body, String idempotencyKey) {
            if (toEmail == null || toEmail.isBlank() || !toEmail.contains("@")) {
                throw new IllegalArgumentException("Địa chỉ email người nhận không hợp lệ: " + toEmail);
            }
            if (!explicitSmtpOverride && javaMailSender != null) {
                try {
                    MimeMessage message = javaMailSender.createMimeMessage();
                    MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
                    helper.setFrom(mailFrom);
                    helper.setTo(toEmail.trim());
                    helper.setSubject(sanitizeHeader(subject));
                    helper.setText(body != null ? body : "", false);
                    if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                        String safeKey = sanitizeHeader(idempotencyKey);
                        message.setHeader("X-Idempotency-Key", safeKey);
                        message.setHeader("Message-ID", "<ess-" + safeKey + "@ess.qnu.edu.vn>");
                    }
                    javaMailSender.send(message);
                    log.info("[MailDeliveryClient] JavaMailSender delivered email -> to={}", toEmail);
                    return;
                } catch (Exception ex) {
                    throw new IllegalStateException("Gửi email qua JavaMailSender thất bại tới " + toEmail + ": " + ex.getMessage(), ex);
                }
            }
            if (mailHost == null || mailHost.isBlank()) {
                throw new IllegalStateException("Chưa cấu hình máy chủ SMTP (spring.mail.host), không thể gửi email tới " + toEmail);
            }

            javax.net.ssl.SSLSocket tlsSocket = null;
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(mailHost, mailPort), timeoutMs);
                socket.setSoTimeout(timeoutMs);

                BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                try {
                    expectCode(reader, 220, "SMTP greeting");
                    sendCmd(writer, reader, "EHLO ess.local", 250);

                    if (startTlsEnabled) {
                        sendCmd(writer, reader, "STARTTLS", 220);
                        tlsSocket = (javax.net.ssl.SSLSocket) ((javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault())
                                .createSocket(socket, mailHost, mailPort, true);
                        tlsSocket.setSoTimeout(timeoutMs);
                        tlsSocket.startHandshake();
                        reader = new BufferedReader(new InputStreamReader(tlsSocket.getInputStream(), StandardCharsets.UTF_8));
                        writer = new BufferedWriter(new OutputStreamWriter(tlsSocket.getOutputStream(), StandardCharsets.UTF_8));
                        sendCmd(writer, reader, "EHLO ess.local", 250);
                    }

                    if ((smtpAuthEnabled || (mailUsername != null && !mailUsername.isBlank()))
                            && mailUsername != null && !mailUsername.isBlank()) {
                        sendCmd(writer, reader, "AUTH LOGIN", 334);
                        sendCmd(writer, reader, java.util.Base64.getEncoder()
                                .encodeToString(mailUsername.getBytes(StandardCharsets.UTF_8)), 334);
                        sendCmd(writer, reader, java.util.Base64.getEncoder()
                                .encodeToString((mailPassword != null ? mailPassword : "").getBytes(StandardCharsets.UTF_8)), 235);
                    }

                    sendCmd(writer, reader, "MAIL FROM:<" + mailFrom + ">", 250);
                    sendCmd(writer, reader, "RCPT TO:<" + toEmail.trim() + ">", 250);
                    sendCmd(writer, reader, "DATA", 354);

                    writer.write("From: " + mailFrom + "\r\n");
                    writer.write("To: " + toEmail.trim() + "\r\n");
                    writer.write("Subject: " + encodeSubjectHeader(subject) + "\r\n");
                    writer.write("MIME-Version: 1.0\r\n");
                    writer.write("Content-Type: text/plain; charset=UTF-8\r\n");
                    writer.write("\r\n");
                    String normalizedBody = (body != null ? body : "")
                            .replace("\r\n", "\n")
                            .replace("\r", "\n");
                    if (normalizedBody.startsWith(".")) {
                        normalizedBody = "." + normalizedBody;
                    }
                    normalizedBody = normalizedBody.replace("\n.", "\n..").replace("\n", "\r\n");
                    writer.write(normalizedBody + "\r\n");
                    writer.write(".\r\n");
                    writer.flush();
                    expectCode(reader, 250, "DATA commit");

                    writer.write("QUIT\r\n");
                    writer.flush();
                    log.info("[MailDeliveryClient] SMTP delivered email via {}:{} -> to={}", mailHost, mailPort, toEmail);
                } finally {
                    if (tlsSocket != null) {
                        try {
                            tlsSocket.close();
                        } catch (IOException ignored) {
                        }
                    }
                    try {
                        writer.close();
                    } catch (IOException ignored) {
                    }
                    try {
                        reader.close();
                    } catch (IOException ignored) {
                    }
                }
            } catch (IOException ex) {
                throw new IllegalStateException("Kết nối SMTP " + mailHost + ":" + mailPort + " thất bại: " + ex.getMessage(), ex);
            }
        }

        private void sendCmd(BufferedWriter writer, BufferedReader reader, String cmd, int expectedCode) throws IOException {
            writer.write(cmd + "\r\n");
            writer.flush();
            expectCode(reader, expectedCode, cmd);
        }

        private void expectCode(BufferedReader reader, int expectedCode, String stage) throws IOException {
            String line;
            String lastLine = null;
            while ((line = reader.readLine()) != null) {
                lastLine = line;
                if (line.length() < 4 || line.charAt(3) != '-') {
                    break;
                }
            }
            if (lastLine == null || lastLine.length() < 3) {
                throw new IllegalStateException("SMTP không phản hồi ở bước " + stage);
            }
            int actualCode;
            try {
                actualCode = Integer.parseInt(lastLine.substring(0, 3));
            } catch (NumberFormatException ex) {
                throw new IllegalStateException("Phản hồi SMTP không hợp lệ ở bước " + stage + ": " + lastLine, ex);
            }
            if (actualCode != expectedCode && !(expectedCode == 250 && (actualCode == 250 || actualCode == 251))) {
                throw new IllegalStateException("SMTP từ chối ở bước " + stage + ": " + lastLine);
            }
        }

        private String encodeSubjectHeader(String value) {
            String clean = sanitizeHeader(value);
            boolean asciiOnly = clean.chars().allMatch(c -> c >= 0x20 && c <= 0x7E);
            if (asciiOnly) {
                return clean;
            }
            return "=?UTF-8?B?" + java.util.Base64.getEncoder()
                    .encodeToString(clean.getBytes(StandardCharsets.UTF_8)) + "?=";
        }

        private String sanitizeHeader(String value) {
            return value == null ? "" : value.replace("\r", " ").replace("\n", " ");
        }
    }
}
