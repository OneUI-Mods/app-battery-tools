package net.ryuya_dev.appbatterytools

import android.annotation.SuppressLint
import android.net.Uri

internal object SesameWebSpacerPolicy {
    private const val HOST = "biz.candyhouse.co"
    private const val ORIGIN = "https://$HOST"

    @SuppressLint("UseKtx") // フック先では AndroidX に依存せず、標準の Uri で判定する。
    fun isSesameWebOrigin(url: String?): Boolean {
        if (url == null) return false
        val uri = Uri.parse(url)
        return matchesOrigin(uri.scheme, uri.host, uri.port, uri.encodedAuthority)
    }

    /** 不正なポートも -1 になるため、利用者情報や不正な表記がないことも確認する。 */
    fun matchesOrigin(scheme: String?, host: String?, port: Int, authority: String?): Boolean =
        scheme == "https" &&
            host == HOST &&
            ((port == -1 && authority == HOST) || (port == 443 && authority == "$HOST:443"))

    // ネイティブ側の URL 確認から実行までにページが遷移する可能性がある。
    val installScript =
        """
        (() => {
          if (location.origin !== "$ORIGIN" || !document.head || window.__abtSesameSpacerCleanup) return;

          const marker = "abt-sesame-compact-spacer";
          const selector = "#root div.MuiBox-root:empty";
          let style = document.getElementById("abt-sesame-spacer");
          if (!style) {
            style = document.createElement("style");
            style.id = "abt-sesame-spacer";
            style.textContent = ".abt-sesame-compact-spacer{height:16px!important;}";
            document.head.appendChild(style);
          }

          function isPlainBox(el) {
            return el.childElementCount === 0 && el.textContent === "" &&
              el.attributes.length === 1 && el.classList.contains("MuiBox-root") &&
              (el.classList.length === 2 ||
                (el.classList.length === 3 && el.classList.contains(marker)));
          }

          function compactSpacers() {
            // 画面遷移で空の要素が別の用途に再利用されたら元に戻す。
            for (const el of document.querySelectorAll("." + marker)) {
              if (!el.matches(selector) || !isPlainBox(el)) el.classList.remove(marker);
            }
            for (const el of document.querySelectorAll(selector)) {
              if (!isPlainBox(el) || el.classList.contains(marker)) continue;
              const cs = getComputedStyle(el);
              const h = Math.round(parseFloat(cs.height));
              if (cs.position === "static" && cs.backgroundColor === "rgba(0, 0, 0, 0)" &&
                  cs.backgroundImage === "none" && (h === 500 || h === 400)) {
                el.classList.add(marker);
              }
            }
          }

          let frame = null;
          const observer = new MutationObserver(() => {
            if (frame !== null) return;
            frame = requestAnimationFrame(() => {
              frame = null;
              compactSpacers();
            });
          });
          window.__abtSesameSpacerCleanup = () => {
            observer.disconnect();
            if (frame !== null) cancelAnimationFrame(frame);
            style.remove();
            for (const el of document.querySelectorAll("." + marker)) el.classList.remove(marker);
            delete window.__abtSesameSpacerCleanup;
          };
          compactSpacers();
          observer.observe(document.documentElement, { childList: true, subtree: true });
        })();
        """
            .trimIndent()

    val cleanupScript =
        """
        (() => {
          if (location.origin !== "$ORIGIN") return;
          window.__abtSesameSpacerCleanup?.();
        })();
        """
            .trimIndent()
}
