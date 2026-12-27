#!/usr/bin/env python3
"""Compatibility entry point for the review document and its --check gate."""
import sys
from table_inventory import main

if __name__ == '__main__':
    sys.argv.extend(['--only', 'review'])
    main()
