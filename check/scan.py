import sys,re
from loguru import logger; logger.remove()
from androguard.core.dex import DEX
d=DEX(open(sys.argv[1],'rb').read())
pat=re.compile(r"(Ljava/util/(List|ArrayList|LinkedList|Deque|ArrayDeque|SequencedCollection|LinkedHashMap|LinkedHashSet|SequencedMap|SortedSet|NavigableSet|Collections);->(removeFirst|removeLast|getFirst|getLast|reversed|addFirst|addLast|firstEntry|lastEntry|pollFirstEntry|putFirst|shuffle)\b|;->(setStatusBarColor|setNavigationBarColor|getStatusBarColor|getNavigationBarColor|setNavigationBarDividerColor|getNavigationBarDividerColor|setStatusBarContrastEnforced|isStatusBarContrastEnforced|setDecorFitsSystemWindows)\(|layoutInDisplayCutoutMode)")
for c in d.get_classes():
    for m in c.get_methods():
        if not m.get_code(): continue
        for i in m.get_instructions():
            o=i.get_output()
            if pat.search(o): print(c.get_name(),m.get_name(),m.get_descriptor(),i.get_name(),o)
