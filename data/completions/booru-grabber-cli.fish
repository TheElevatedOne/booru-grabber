# fish completion for booru-grabber-cli

function __booru_grabber_sites
    booru-grabber-cli --list-sites 2>/dev/null | cut -f1
end

complete -c booru-grabber-cli -f
complete -c booru-grabber-cli -s h -l help -d 'Show help'
complete -c booru-grabber-cli -s v -l version -d 'Show the version'
complete -c booru-grabber-cli -s t -l tags -x -d 'Tags to search for'
complete -c booru-grabber-cli -s s -l sources -x -a '(__booru_grabber_sites)' -d 'Source websites'
complete -c booru-grabber-cli -s p -l page -x -d 'Starting page'
complete -c booru-grabber-cli -s m -l max -x -d 'Maximum number of returned images'
complete -c booru-grabber-cli -s i -l perpage -x -d 'Images per page'
complete -c booru-grabber-cli -s l -l location -x -a '(__fish_complete_directories)' -d 'Folder to save images in'
complete -c booru-grabber-cli -s f -l filename -x -d 'Filename format'
complete -c booru-grabber-cli -s u -l user -x -d 'Username to log into the sources'
complete -c booru-grabber-cli -s w -l password -x -d 'Password to log into the sources'
complete -c booru-grabber-cli -s b -l blacklist -d 'Download blacklisted images'
complete -c booru-grabber-cli -l tags-blacklist -x -d 'Tags to remove from results'
complete -c booru-grabber-cli -s r -l postfilter -x -d 'Filter results'
complete -c booru-grabber-cli -s n -l no-duplicates -d 'Remove duplicates from results'
complete -c booru-grabber-cli -s d -l debug -d 'Show debug messages'
complete -c booru-grabber-cli -l tags-min -x -d 'Minimum count for returned tags'
complete -c booru-grabber-cli -l tags-format -x -d 'Format for returned tags'
complete -c booru-grabber-cli -l ignore-error -d "Don't exit on error"
complete -c booru-grabber-cli -l proxy -x -d 'Use the given proxy'
complete -c booru-grabber-cli -l no-login -d 'Disable auto login'
complete -c booru-grabber-cli -s j -l json -d 'Output results as JSON'
complete -c booru-grabber-cli -l load-details -d 'Load the details page of each result'
complete -c booru-grabber-cli -l get-details -x -d 'Parse the details of the given image page'
complete -c booru-grabber-cli -l load-tag-database -d 'Load the tag database of the given sources'
complete -c booru-grabber-cli -l return-count -d 'Return the total image count'
complete -c booru-grabber-cli -l return-tags -d 'Return the tags of a search'
complete -c booru-grabber-cli -l return-pure-tags -d 'Return the tag list of the sources'
complete -c booru-grabber-cli -l return-images -d 'Return the found images'
complete -c booru-grabber-cli -l download -d 'Download the found images'
complete -c booru-grabber-cli -l tags-file -d 'Save the tags of each downloaded file in a .txt file next to it'
complete -c booru-grabber-cli -l skip-ext -x -d "Don't download files with these extensions"
complete -c booru-grabber-cli -l list-sites -d 'List the configured sites'
complete -c booru-grabber-cli -l profile -x -a '(__fish_complete_directories)' -d 'Keep all settings and data in this directory'
complete -c booru-grabber-cli -l portable -d 'Keep settings and data next to the program'
complete -c booru-grabber-cli -l import-profile -x -a '(__fish_complete_directories)' -d 'Import a profile of the original Qt program'
complete -c booru-grabber-cli -l import-session -r -F -d 'Use your browser session (HAR or cookies.txt) for the -s sites'
complete -c booru-grabber-cli -l import-browser -x -a '(booru-grabber-cli --list-browsers 2>/dev/null | string split -f1 " ")' -d 'Read the -s sites cookies from an installed browser'
complete -c booru-grabber-cli -l list-browsers -d 'List the browser profiles --import-browser can read'
