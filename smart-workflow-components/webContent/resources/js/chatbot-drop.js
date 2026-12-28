/* drag and drop mixin of AiChatbot: files dropped on a chatbot are attached. */
var AiChatbotFileDrop = (function() {
  var dropsOutsideChatbotsPrevented = false;

  /* once per root: ajax updates replace only its parts */
  function enableFileDrop(chat) {
    var chatbot = this;
    var dropTarget = chat.root.querySelector('.chatbot-drop');
    if (!chat.fileInput || !dropTarget || chat.root.hasAttribute('data-file-drop-enabled')) { return; }
    chat.root.setAttribute('data-file-drop-enabled', 'true');
    preventDropsOutsideChatbots();
    var clientId = chat.root.id;

    // entering any part shows the drop target, which then gets every further event of the drag
    chat.root.addEventListener('dragenter', function(event) {
      if (!isFileDrag(event)) { return; }
      event.preventDefault();
      showDropTarget(clientId, true);
    });
    dropTarget.addEventListener('dragenter', function(event) {
      if (isFileDrag(event)) { event.preventDefault(); }
    });
    dropTarget.addEventListener('dragover', function(event) {
      if (!isFileDrag(event)) { return; }
      event.preventDefault();
      var currentChat = chatbot.findParts(clientId);
      event.dataTransfer.dropEffect = currentChat && !chatbot.isBusy(currentChat) ? 'copy' : 'none';
    });
    dropTarget.addEventListener('dragleave', function(event) {
      if (isFileDrag(event)) { showDropTarget(clientId, false); }
    });
    dropTarget.addEventListener('drop', function(event) {
      if (!isFileDrag(event)) { return; }
      event.preventDefault();
      showDropTarget(clientId, false);
      var currentChat = chatbot.findParts(clientId);
      if (currentChat && !chatbot.isBusy(currentChat)) {
        uploadDroppedFiles(currentChat, event.dataTransfer.files);
      }
    });
  }

  function isFileDrag(event) {
    var types = event.dataTransfer?.types;
    return !!types && Array.prototype.indexOf.call(types, 'Files') >= 0;
  }

  function showDropTarget(clientId, shown) {
    document.getElementById(clientId)?.classList.toggle('chatbot-dragging', shown);
  }

  /* uploads like a choice in the file dialog */
  function uploadDroppedFiles(chat, files) {
    if (!files || files.length === 0) { return; }
    chat.fileInput.files = files;
    chat.fileInput.dispatchEvent(new Event('change', { bubbles: true }));
  }

  /* a file dropped next to the chatbot would make the browser leave the page and lose the chat */
  function preventDropsOutsideChatbots() {
    if (dropsOutsideChatbotsPrevented) { return; }
    dropsOutsideChatbotsPrevented = true;
    ['dragover', 'drop'].forEach(function(type) {
      window.addEventListener(type, function(event) {
        if (!isFileDrag(event) || event.defaultPrevented || browserHandlesDrop(event.target)) { return; }
        event.preventDefault();
        if (type === 'dragover') { event.dataTransfer.dropEffect = 'none'; }
      });
    });
    // hide the drop target however the drag ends
    ['drop', 'dragend'].forEach(function(type) {
      window.addEventListener(type, function() {
        document.querySelectorAll('.chatbot-dragging').forEach(function(root) {
          root.classList.remove('chatbot-dragging');
        });
      });
    });
  }

  function browserHandlesDrop(target) {
    return target instanceof Element
      && target.closest('input[type="file"], [contenteditable=""], [contenteditable="true"]') !== null;
  }

  return {
    enableFileDrop: enableFileDrop
  };
}());
