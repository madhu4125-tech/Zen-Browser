package app.zenbrowser.android.translation

import org.json.JSONArray
import org.json.JSONObject

data class ReaderArticle(
    val title: String,
    val byline: String,
    val siteName: String,
    val url: String,
    val paragraphs: List<ReaderBlock>,
    val estimatedMinutes: Int
)

data class ReaderBlock(
    val type: String, // "h2", "h3", "p", "blockquote", "li"
    val text: String
)

/**
 * Generates safe, self-contained JavaScript snippets for:
 * 1. DOM text extraction & in-place on-device translation (excluding scripts, code, inputs).
 * 2. Restoring original DOM text without reloading.
 * 3. Extracting clean editorial article content for Reading Mode.
 * 4. Passive video resource scanning in the page DOM (no DRM bypass).
 */
object PageTranslator {

    val EXTRACT_TEXT_NODES_JS: String = """
        (function() {
          try {
            if (!document.body) return;
            var EXCLUDED = {
              'SCRIPT':1,'STYLE':1,'NOSCRIPT':1,'CODE':1,'PRE':1,'KBD':1,'SAMP':1,
              'TEXTAREA':1,'INPUT':1,'SELECT':1,'OPTION':1,'SVG':1,'MATH':1,'CANVAS':1,'IFRAME':1
            };
            window.__zenTransNodes = window.__zenTransNodes || [];
            var texts = [];
            var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, {
              acceptNode: function(node) {
                if (!node.nodeValue || node.nodeValue.trim().length < 2) return NodeFilter.FILTER_REJECT;
                var parent = node.parentElement;
                if (!parent) return NodeFilter.FILTER_REJECT;
                if (parent.hasAttribute('data-zen-translated')) return NodeFilter.FILTER_REJECT;
                var cur = parent;
                while (cur) {
                  if (EXCLUDED[cur.tagName]) return NodeFilter.FILTER_REJECT;
                  if (cur.isContentEditable) return NodeFilter.FILTER_REJECT;
                  if (cur.getAttribute && cur.getAttribute('translate') === 'no') return NodeFilter.FILTER_REJECT;
                  cur = cur.parentElement;
                }
                var style = window.getComputedStyle(parent);
                if (style && (style.display === 'none' || style.visibility === 'hidden')) return NodeFilter.FILTER_REJECT;
                return NodeFilter.FILTER_ACCEPT;
              }
            });
            var count = 0;
            var MAX = 160;
            var n;
            while ((n = walker.nextNode()) && count < MAX) {
              var id = window.__zenTransNodes.length;
              var orig = n.nodeValue;
              window.__zenTransNodes.push({ node: n, orig: orig });
              texts.push({ id: id, text: orig.trim() });
              count++;
            }
            if (texts.length > 0 && window.${TranslationBridge.LISTENER_NAME} && typeof window.${TranslationBridge.LISTENER_NAME}.postMessage === 'function') {
              window.${TranslationBridge.LISTENER_NAME}.postMessage(
                JSON.stringify({
                  type: '${TranslationBridge.TYPE_TEXT_BATCH}',
                  items: texts,
                  sample: texts.slice(0, 20).map(function(i){ return i.text; }).join(' ')
                })
              );
            }
          } catch (e) {}
        })();
    """.trimIndent()

    fun buildApplyTranslationsJs(translations: List<Pair<Int, String>>): String {
        val array = JSONArray()
        for ((id, translated) in translations) {
            val obj = JSONObject()
            obj.put("id", id)
            obj.put("text", translated)
            array.put(obj)
        }
        return """
            (function() {
              window.__zenApplyingTrans = true;
              try {
                var items = $array;
                var store = window.__zenTransNodes || [];
                for (var i = 0; i < items.length; i++) {
                  var item = items[i];
                  var rec = store[item.id];
                  if (rec && rec.node && rec.node.parentElement) {
                    rec.node.nodeValue = item.text;
                    rec.node.parentElement.setAttribute('data-zen-translated', '1');
                  }
                }
              } catch (e) {} finally {
                window.__zenApplyingTrans = false;
              }
            })();
        """.trimIndent()
    }

    val RESTORE_ORIGINAL_JS: String = """
        (function() {
          window.__zenApplyingTrans = true;
          try {
            var store = window.__zenTransNodes || [];
            for (var i = 0; i < store.length; i++) {
              var rec = store[i];
              if (rec && rec.node && rec.orig !== undefined) {
                rec.node.nodeValue = rec.orig;
                if (rec.node.parentElement) {
                  rec.node.parentElement.removeAttribute('data-zen-translated');
                }
              }
            }
            window.__zenTransNodes = [];
          } catch (e) {} finally {
            window.__zenApplyingTrans = false;
          }
        })();
    """.trimIndent()

    val OBSERVE_DYNAMIC_CONTENT_JS: String = """
        (function() {
          try {
            if (window.__zenObserverInstalled) return;
            window.__zenObserverInstalled = true;
            var timer = null;
            var observer = new MutationObserver(function(mutations) {
              if (window.__zenApplyingTrans) return;
              var hasAdded = false;
              for (var i = 0; i < mutations.length; i++) {
                if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
                  hasAdded = true;
                  break;
                }
              }
              if (!hasAdded) return;
              clearTimeout(timer);
              timer = setTimeout(function() {
                if (window.__zenAutoReextract && !window.__zenApplyingTrans) {
                  $EXTRACT_TEXT_NODES_JS
                }
              }, 1200);
            });
            observer.observe(document.body, { childList: true, subtree: true });
            window.__zenAutoReextract = true;
          } catch (e) {}
        })();
    """.trimIndent()

    val DISABLE_DYNAMIC_OBSERVER_JS: String = """
        (function() { window.__zenAutoReextract = false; })();
    """.trimIndent()

    val EXTRACT_ARTICLE_JS: String = """
        (function() {
          try {
            var root = document.querySelector('article') || document.querySelector('main') || document.querySelector('[role="main"]') || document.body;
            var h1 = document.querySelector('h1');
            var title = (h1 && h1.innerText ? h1.innerText.trim() : '') || document.title || '';
            var metaAuthor = document.querySelector('meta[name="author"]');
            var byline = metaAuthor ? (metaAuthor.getAttribute('content') || '') : '';
            var metaSite = document.querySelector('meta[property="og:site_name"]');
            var siteName = metaSite ? (metaSite.getAttribute('content') || '') : window.location.hostname;
            var blocks = [];
            var nodes = root.querySelectorAll('h2, h3, p, blockquote, li');
            for (var i = 0; i < nodes.length && blocks.length < 220; i++) {
              var el = nodes[i];
              if (el.closest('nav, header, footer, aside, form, script, style')) continue;
              var t = (el.innerText || '').trim();
              if (t.length < 20 && el.tagName !== 'H2' && el.tagName !== 'H3') continue;
              if (t.length < 3) continue;
              blocks.push({ type: el.tagName.toLowerCase(), text: t });
            }
            if (window.${TranslationBridge.LISTENER_NAME} && typeof window.${TranslationBridge.LISTENER_NAME}.postMessage === 'function') {
              window.${TranslationBridge.LISTENER_NAME}.postMessage(
                JSON.stringify({
                  type: '${TranslationBridge.TYPE_ARTICLE}',
                  title: title,
                  byline: byline,
                  siteName: siteName,
                  blocks: blocks
                })
              );
            }
          } catch (e) {}
        })();
    """.trimIndent()

    val DETECT_VIDEO_ELEMENTS_JS: String = """
        (function() {
          try {
            var urls = [];
            var videos = document.querySelectorAll('video, video source');
            for (var i = 0; i < videos.length && urls.length < 20; i++) {
              var src = videos[i].currentSrc || videos[i].getAttribute('src') || '';
              if (src && src.indexOf('http') === 0) {
                urls.push(src);
              }
            }
            return JSON.stringify(urls);
          } catch (e) {
            return '[]';
          }
        })();
    """.trimIndent()

    fun parseTextBatch(jsonPayload: String): Pair<String, List<Pair<Int, String>>> {
        val obj = JSONObject(jsonPayload)
        val sample = obj.optString("sample", "")
        val items = obj.optJSONArray("items") ?: JSONArray()
        val list = ArrayList<Pair<Int, String>>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optInt("id", -1)
            val text = item.optString("text", "")
            if (id >= 0 && text.isNotEmpty()) {
                list.add(id to text)
            }
        }
        return sample to list
    }

    fun parseArticle(url: String, jsonPayload: String): ReaderArticle? {
        return runCatching {
            val obj = JSONObject(jsonPayload)
            val title = obj.optString("title", "").trim()
            val byline = obj.optString("byline", "").trim()
            val siteName = obj.optString("siteName", "").trim()
            val arr = obj.optJSONArray("blocks") ?: JSONArray()
            val blocks = ArrayList<ReaderBlock>(arr.length())
            var wordCount = 0
            for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                val type = b.optString("type", "p")
                val text = b.optString("text", "").trim()
                if (text.isNotEmpty()) {
                    blocks.add(ReaderBlock(type, text))
                    wordCount += text.split(Regex("\\s+")).size
                }
            }
            val minutes = (wordCount / 220).coerceAtLeast(1)
            ReaderArticle(
                title = title.ifBlank { siteName.ifBlank { "Article" } },
                byline = byline,
                siteName = siteName,
                url = url,
                paragraphs = blocks,
                estimatedMinutes = minutes
            )
        }.getOrNull()
    }
}
